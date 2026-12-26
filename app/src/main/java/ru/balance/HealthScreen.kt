package ru.balance

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.balance.domain.*
import java.time.LocalDate

@Composable
internal fun Book.HealthScreen(go: (String) -> Unit) {
    val today = LocalDate.now()
    var input by rememberSaveable { mutableStateOf("") }
    val reserve = if (input.isBlank()) 0L else parseMoney(input)?.takeIf { it >= 0 }
    val h = remember(this, today, reserve) {
        try { reserve?.let { health(today, it) } } catch (_: ArithmeticException) { null }
    }
    val daily = h?.daily
    val limitingDate = h?.limitingDate
    Panel {
        Title("Ориентир на день")
        if (h != null && daily != null) {
            val ink = if (h.deficit > 0) negative else if (daily > 0) positive else primary
            Text(money(daily), style = MaterialTheme.typography.headlineLarge, color = ink, fontWeight = FontWeight.Bold)
            Caption("На дополнительные расходы до конца месяца. Дней с учётом сегодняшнего — " + h.days + ".")
            when {
                h.deficit > 0 -> Text("Начиная с " + h.deficitDate?.shortRu() +
                    " может не хватить денег. Максимальная нехватка — " + money(h.deficit) + ".", color = negative)
                limitingDate != null -> Text("Сумму ограничивает остаток на " + limitingDate.shortRu() +
                    " до зачисления доходов.")
                else -> Text("Сумму ограничивает бюджет до конца месяца.")
            }
        } else if (h != null) {
            Text("Для расчёта нужен остаток на действующем счёте.")
            Link("Добавить счёт") { go("account") }
        }
        OutlinedTextField(input, { input = it.take(18) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Неприкосновенный запас, ₽") }, placeholder = { Text("0") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), isError = h == null)
        Caption("Запас действует только в этом расчёте. Введите сумму, которую хотите сохранить.")
        if (h == null) Text("Проверьте сумму запаса и данные книги.", color = negative)
    }
    if (h != null) {
        h.priority?.let { priority -> Recommendation(priority, go) }
        Panel {
            Title("До конца месяца")
            metric("Доступно сейчас", money(h.liquid))
            metric("Ожидаемые доходы", money(h.income), positive)
            metric("Расходы по плану", money(h.planned))
            metric("Платежи по долгам", money(h.payments))
            if (h.graceExtra > 0) metric("Доплата для льготы", money(h.graceExtra))
            if (h.reserve > 0) metric("Запас", money(h.reserve))
            HorizontalDivider()
            metric("Останется без новых трат", money(h.available), if (h.available < 0) negative else positive)
            h.budgetFree?.let { metric("Свободно по бюджету", money(it)) }
            Caption("Учитываем активные счета, свои средства на картах и непроведённые расходы. Ожидаемые доходы поступают после трат за день.")
            Link("Открыть календарь") { go("calendar") }
        }
        Panel {
            Title("Долговая нагрузка")
            h.debtLoadPercent?.let {
                metric("Доля платежей в доходе", "$it %")
                progress(it.toLong(), 100, if (it > 100) negative else primary)
                Caption("Внесённые и оставшиеся платежи за месяц относительно дохода по бюджету.")
            } ?: Caption("Добавьте доход или укажите его в бюджете для расчёта доли платежей.")
            Link("Семейный бюджет") { go("budget") }
        }
    }
    Action("Анализ расходов") { go("spending") }
}

@Composable
private fun Book.Recommendation(item: DebtPriority, go: (String) -> Unit) {
    val debt = item.debt
    val date = item.date?.shortRu().orEmpty()
    val amount = money(item.amount)
    Panel {
        Title("В первую очередь · " + debt.name)
        Text(when (item.reason) {
            PriorityReason.OVERDUE -> "Дата платежа $date прошла. Проверьте, остались ли к оплате $amount, и уточните дату у банка."
            PriorityReason.DUE -> "К $date предусмотрите $amount на очередной платёж."
            PriorityReason.GRACE -> "До $date для сохранения льготы нужно внести $amount. Уточните сумму в выписке."
            PriorityReason.RATE -> "Здесь самая высокая ставка — " + java.math.BigDecimal.valueOf(effective(debt).rate.toLong(), 2)
                .stripTrailingZeros().toPlainString().replace('.', ',') + " %. После обязательных платежей сравните варианты досрочного взноса."
        })
        if (item.reason == PriorityReason.RATE) Link("Сравнить варианты") { go("calculator:" + debt.id) }
        else Link("Открыть обязательство") { go("debt:" + debt.id) }
    }
}
