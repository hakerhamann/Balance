package ru.balance.domain

import java.time.LocalDate

/** Отдельная книга примеров, без подключения к семейному пространству. */
fun demo(today: LocalDate = LocalDate.now()): Book {
    val anna = "Анна"
    val ivan = "Иван"
    val first = today.withDayOfMonth(1)
    val wallet = Account("Кошелёк", 740_000)
    val main = Account("Семейная карта", 100_000, "Дебетовая карта")
    val reserve = Account("Резерв", 5_000_000, "Накопительный счёт")
    val loan = Debt(
        "Автомобиль", 95_000_000, 53_000_000, 1490, 2_340_000,
        today.plusDays(6).toString(), "Автокредит", "Банк Север", ivan
    )
    val card = Debt(
        "Покупки", 15_000_000, 0, 2790, 100_000, today.plusDays(11).toString(),
        "Кредитная карта", "Банк Озеро", anna, 15_000_000,
        today.plusDays(18).toString(), 846_000, cashRate = 3790, graceSince = today.toString()
    )
    val book = Book(
        accounts = listOf(main, wallet, reserve),
        debts = listOf(loan, card),
        goals = listOf(Goal("Резерв на три месяца", 30_000_000, reserve.opening, today.plusYears(1).toString())),
        members = listOf(anna, ivan),
        limits = mapOf("Продукты" to 3_000_000, "Отдых" to 1_000_000, "Спонтанные" to 800_000),
        incomePlan = 18_500_000,
        plans = listOf(
            Planned("Связь", Kind.EXPENSE, 85_000, main.id, "Прочее", today.toString()),
            Planned("Продукты", Kind.EXPENSE, 420_000, main.id, "Продукты",
                today.plusDays(2).toString(), Frequency.WEEKLY),
            Planned("Зарплата Анны", Kind.INCOME, 9_000_000, main.id, "Зарплата",
                first.plusMonths(1).toString(), member = anna),
            Planned("Аренда", Kind.EXPENSE, 3_800_000, main.id, "Дом",
                first.plusMonths(1).plusDays(4).toString(), member = anna),
            Planned("Зарплата Ивана", Kind.INCOME, 9_500_000, main.id, "Зарплата",
                first.plusMonths(1).plusDays(12).toString(), member = ivan)
        )
    )
    val last = first.minusMonths(1).toString()
    val start = first.toString()
    val now = today.toString()
    // Четыре предыдущих месяца добавляют 24 000 ₽ к стартовой тысяче.
    val previous = listOf(8_600_000L, 9_300_000L, 8_100_000L, 9_800_000L)
        .flatMapIndexed { index, income ->
            val month = first.minusMonths(5L - index)
            val saving = listOf(400_000L, 850_000L, 200_000L, 950_000L)[index]
            listOf(
                Entry(Kind.INCOME, income, main.id, month.toString(), "Зарплата", ivan),
                Entry(Kind.EXPENSE, 3_800_000, main.id, month.plusDays(2).toString(), "Дом", anna),
                Entry(Kind.EXPENSE, 2_500_000, main.id, month.plusDays(6).toString(), "Продукты", ivan),
                Entry(Kind.EXPENSE, income - saving - 6_300_000, main.id,
                    month.plusDays(16).toString(), "Прочее", anna)
            )
        }
    fun day(n: Int) = minOf(first.plusDays(n.toLong()), today).toString()
    val entries = previous + listOf(
        Entry(Kind.INCOME, 9_500_000, main.id, last, "Зарплата", ivan),
        Entry(Kind.EXPENSE, 3_800_000, main.id, last, "Дом", ivan, "Аренда"),
        Entry(Kind.EXPENSE, 2_250_000, main.id, last, "Продукты", anna),
        Entry(Kind.EXPENSE, 430_000, main.id, last, "Отдых", anna, "Концерт", true),
        Entry(Kind.INCOME, 9_000_000, main.id, start, "Зарплата", anna),
        Entry(Kind.INCOME, 9_500_000, main.id, day(12), "Зарплата", ivan),
        Entry(Kind.PAYMENT, 2_340_000, main.id, day(14), "Кредит", ivan, debtId = loan.id, interest = 658_083),
        Entry(Kind.EXPENSE, 3_800_000, main.id, day(4), "Дом", anna, "Аренда"),
        Entry(Kind.EXPENSE, 530_000, main.id, day(9), "Транспорт", ivan, "Бензин"),
        Entry(Kind.EXPENSE, 846_000, "", now, "Продукты", anna, "Супермаркет", debtId = card.id),
        Entry(Kind.EXPENSE, 185_000, wallet.id, now, "Отдых", ivan, "Кафе", true)
    )
    return entries.fold(book, Book::post)
}
