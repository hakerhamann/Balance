package ru.balance.domain

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.serialization.Serializable

@Serializable
enum class Frequency { ONCE, WEEKLY, MONTHLY, YEARLY }

@Serializable
data class Planned(
    val title: String,
    val kind: Kind,
    val amount: Long,
    val accountId: String,
    val category: String,
    val start: String,
    val frequency: Frequency = Frequency.MONTHLY,
    val id: String = UUID.randomUUID().toString(),
    val member: String = ""
)

data class PlannedEvent(
    val date: LocalDate,
    val title: String,
    val kind: Kind,
    val amount: Long,
    val planId: String = "",
    val debtId: String = "",
    internal val attempt: Int = 0,
    internal val source: Planned? = null,
    val original: LocalDate = date,
    val partial: Boolean = false
)

data class ForecastDay(
    val date: LocalDate,
    val events: List<PlannedEvent>,
    val income: Long,
    val expenses: Long,
    val payments: Long,
    val balance: Long
)

// Сохраняем связь с шаблоном даже после его удаления. Дата и номер попытки входят в ключ журнала.
val Entry.plannedId: String? get() =
    if (id.startsWith("plan|")) id.substringAfter('|').substringBefore('|') else null

internal fun Book.validatePlans() {
    require(plans.distinctBy { it.id }.size == plans.size) { "Повтор плана" }
    for (item in plans) {
        require(item.member.isEmpty() || item.member in members) { "Неизвестный участник" }
        require(item.id.isNotBlank() && '|' !in item.id)
        require(item.kind == Kind.INCOME || item.kind == Kind.EXPENSE)
        require(item.amount in 1..999_999_999_999_999L) { "Проверьте сумму" }
        require(item.title.isNotBlank() && item.title.length <= 100) { "Укажите название" }
        require(item.category.isNotBlank() && item.category.length <= 100) { "Укажите категорию" }
        require(accounts.any { it.id == item.accountId }) { "Счёт не найден" }
        require(item.start.length == 10 && runCatching { LocalDate.parse(item.start).year in 1..9999 }.getOrDefault(false)) {
            "Проверьте дату начала"
        }
    }
}

fun Book.withPlan(item: Planned): Book {
    require(accounts.any { it.id == item.accountId && !it.archived }) { "Выберите действующий счёт" }
    val next = if (plans.any { it.id == item.id }) plans.map { if (it.id == item.id) item else it }
        else plans + item
    val retained = exceptions.filter { it.planId != item.id ||
        (item.frequency != Frequency.ONCE && item.occurs(LocalDate.parse(it.date))) }
    require(retained.size == exceptions.size) { "Сначала сбросьте исключения вне нового расписания" }
    return copy(plans = next).checked()
}

fun Book.removePlan(id: String): Book = copy(moves = moves.filterNot { it.planId == id }, plans = plans.filterNot { it.id == id }, exceptions = exceptions.filterNot { it.planId == id })

internal fun Planned.occurs(date: LocalDate): Boolean {
    val first = LocalDate.parse(start)
    if (date < first) return false
    return when (frequency) {
        Frequency.ONCE -> date == first
        Frequency.WEEKLY -> date.dayOfWeek == first.dayOfWeek
        Frequency.MONTHLY -> date == first.plusMonths(ChronoUnit.MONTHS.between(YearMonth.from(first), YearMonth.from(date)))
        Frequency.YEARLY -> date == first.withYear(date.year)
    }
}

private fun Planned.event(date: LocalDate, history: List<Entry>, change: Occurrence?, target: LocalDate): PlannedEvent? {
    if (!occurs(date) || history.any { !it.cancelled }) return null
    val actual = if (change == null) amount else change.amount ?: return null
    return PlannedEvent(target, title, kind, actual, id, attempt = history.size, source = this, original = date)
}

/** Повтор той же команды, даже после отмены, никогда не создаёт вторую запись. */
fun Book.confirmPlan(event: PlannedEvent, today: LocalDate = LocalDate.now()): Book {
    require(event.date <= today) { "Будущая операция пока недоступна" }
    val key = "plan|${event.planId}|${event.original}|${event.attempt}"
    if (entries.any { it.id == key }) return this
    val plan = requireNotNull(plans.singleOrNull { it.id == event.planId }) { "План удалён" }
    require(calendar(event.date, event.date).any { it == event }) { "План изменился. Откройте календарь заново" }
    return post(Entry(plan.kind, event.amount, plan.accountId, event.date.toString(),
        plan.category, plan.member.ifEmpty { members.first() }, comment = plan.title, id = key))
}

fun Book.confirmPlan(id: String, date: LocalDate, today: LocalDate = LocalDate.now()): Book {
    val day = date.toString()
    val original = moves.find { it.planId == id && it.target == day }?.original ?: day
    if (entries.any { it.plannedId == id && it.originalDay == original }) return this
    val event = requireNotNull(calendar(date, date).singleOrNull { it.planId == id && id.isNotEmpty() }) {
        "Нет операции на эту дату"
    }
    return confirmPlan(event, today)
}

/** Диапазон замкнутый. По картам в общий бюджет входит обязательный минимум без доплаты за льготу. */
fun Book.calendar(from: LocalDate, through: LocalDate, today: LocalDate = LocalDate.now()): List<PlannedEvent> {
    val snapshot = at(today)
    if (snapshot !== this) return snapshot.calendar(from, through, today)
    val span = ChronoUnit.DAYS.between(from, through)
    require(span in 0L..365L) { "Укажите интервал до 366 дней" }
    val events = planEvents(from,through).toMutableList()
    for (debt in debts) events.addAll(paymentEvents(debt, from, through))
    return events.sortedBy { it.date }
}

/** Общий источник плановых дат. При переносе исполнение связано с исходной датой. */
internal fun Book.planEvents(from:LocalDate,through:LocalDate):List<PlannedEvent> {
    if (plans.isEmpty()) return emptyList()
    val events = mutableListOf<PlannedEvent>()
    val history = entries.filter { it.plannedId != null }.groupBy { it.plannedId to it.originalDay }
    val changes = exceptions.associateBy { it.planId to it.date }
    val moved = moves.associateBy { it.planId to it.original }
    val targets = moves.filter { LocalDate.parse(it.target) in from..through }.groupBy { it.planId }
    val enabled = accounts.filterNot { it.archived }.map { it.id }.toSet()
    plans.filter { it.accountId in enabled }.forEach { plan ->
        fun append(original:LocalDate,date:LocalDate) {
            val key = plan.id to original.toString()
            plan.event(original, history[key].orEmpty(), changes[key], date)?.let(events::add)
        }
        targets[plan.id].orEmpty().forEach { append(LocalDate.parse(it.original),LocalDate.parse(it.target)) }
        val anchor = LocalDate.parse(plan.start)
        val period = when (plan.frequency) {
            Frequency.WEEKLY -> ChronoUnit.WEEKS
            Frequency.MONTHLY -> ChronoUnit.MONTHS
            Frequency.YEARLY -> ChronoUnit.YEARS
            Frequency.ONCE -> null
        }
        var index = period?.between(anchor,from)?.coerceAtLeast(0) ?: 0L
        while (true) {
            val date = period?.let { anchor.plus(index,it) } ?: anchor
            if (date>through) break
            if (date>=from && (plan.id to date.toString()) !in moved) append(date,date)
            if (period==null) break
            index++
        }
    }
    return events.sortedBy { it.date }
}

internal fun Book.paymentEvents(debt: Debt, from: LocalDate, through: LocalDate) = sequence {
    val imported = imports.lastOrNull { it.debtId==debt.id && "schedule" in it.product }
    val complete = imported?.full==true && activePoints(debt).isNotEmpty()
    if (debt.id in bankHistory && (complete || !canForecast(debt))) {
        val data = snapshot(debt.id)?.data
        val known = activePoints(debt).filter { !it.paid && it.date > data?.day.orEmpty() }.associate { it.date to it.amount }.toMutableMap()
        val holiday = data?.get(Field.HOLIDAY_START)?.let { start -> data[Field.HOLIDAY_END]?.let { start..it } }
        if (!complete && debt.due != UNKNOWN_DATE && debt.payment>0 && holiday?.contains(debt.due)!=true) known.putIfAbsent(debt.due,
            (debt.payment - (data?.amount(Field.PAID) ?: 0L)).coerceAtLeast(0L))
        var credit = regularPayments[debt.id].orEmpty().filter { afterCutoff(it,data?.day) }.map { it.amount }.total()
        for ((key,amount) in known.toSortedMap()) {
            val date = LocalDate.parse(key)
            val left = (amount-credit).coerceAtLeast(0L)
            credit = (credit-amount).coerceAtLeast(0L)
            if (left>0 && date in from..through && liability(debt)>0)
                yield(PlannedEvent(date,debt.name,Kind.PAYMENT,left,debtId=debt.id,partial=left<amount))
        }
        return@sequence
    }
    val periods = dues(debt)
    val opening = remaining(debt)
    var balance = opening
    val cash = if (debt.card) cardBalance(debt).cash else 0L
    for (i in 0L until MONTHS.toLong()) {
        val date = periods.date(i)
        if (balance == 0L || date > through) break
        val outstanding = periods.unpaid(i)
        if (outstanding == 0L) continue
        val split = contract(debt).cashLeft(balance, opening, cash)
        val interest = periods.charge(i, balance, split, 0, contract(debt), billing(debt).daily, accrual(debt))
        val amount = minOf(outstanding, Math.addExact(balance, interest))
        if (date >= from) yield(PlannedEvent(date, debt.name, Kind.PAYMENT, amount, debtId = debt.id, partial=periods.partiallyPaid(i)))
        balance -= (amount - interest).coerceAtLeast(0)
    }
}

/** Сохраняет фактическую дату просрочки. Для резерва учитываем её в первый день. */
fun Book.overdue(today: LocalDate): List<PlannedEvent> {
    val current = at(today)
    return debts.flatMap { debt ->
        current.paymentEvents(debt, LocalDate.parse(debt.due), today.minusDays(1))
    }.sortedBy { it.date }
}

fun Book.dailyForecast(today: LocalDate, through: LocalDate): List<ForecastDay> {
    val calendar = (overdue(today) + calendar(today, through, today)).groupBy { maxOf(today, it.date) }
    var balance = at(today).cash
    return (0L..ChronoUnit.DAYS.between(today, through)).map { index ->
        val date = today.plusDays(index)
        val events = calendar[date].orEmpty()
        fun sum(kind: Kind) = events.filter { it.kind == kind }.map { it.amount }.total()
        val income = sum(Kind.INCOME)
        val expenses = sum(Kind.EXPENSE)
        val payments = sum(Kind.PAYMENT)
        balance = cashForecast(balance, income, expenses, payments)
        ForecastDay(date, events, income, expenses, payments, balance)
    }
}
