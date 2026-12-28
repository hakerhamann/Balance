package ru.balance.domain

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId

enum class SignalType(val label: String, val kind: Kind? = null) {
    PURCHASE("Покупка",Kind.EXPENSE), REFUND("Возврат",Kind.REFUND),
    PAYMENT("Платёж",Kind.PAYMENT), CASH("Снятие",Kind.WITHDRAWAL), FEE("Комиссия",Kind.EXPENSE),
    INTEREST("Проценты"), TRANSFER("Перевод"), TOP_UP("Пополнение"), MINIMUM("Минимум"),
    LIMIT("Новый лимит"), RATE("Ставка")
}

@Serializable data class BankSignal(val id: String,val bank: Bank,val type: SignalType,
    val time: Long,val amount: Long,val mask: String?) {
    fun entry(debt: Debt,account: String,owner: String,interest: Long = 0): Entry {
        val kind=requireNotNull(type.kind)
        require(bank.title==debt.bank && (debt.card || kind==Kind.PAYMENT))
        require(kind==Kind.PAYMENT || interest==0L)
        val day=Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
        return Entry(kind,amount,account,day.toString(),member=owner,debtId=debt.id,interest=interest,id="push|$id")
    }
}

object SignalParser {
    private val forbidden=Regex("код|otp|парол|пин|pin|cvv|cvc|подтвер|вход|авторизац|отказ|отклон|отмен|предстоит|планиру|будет|ожида|не прош|не выполн|недостаточно|заблокир|неуспеш|запрос|ссылка|https?://")
    private val price=Regex("""(?<![\d.,-])(\d+(?: \d{3})*(?:[.,]\d{1,2})?)\s*(?:₽|руб|rub)""")
    fun read(bank: Bank, packageId: String, event: String, time: Long, text: String): BankSignal? {
        if (bank==Bank.OTHER || text.length !in 4..800) return null
        val s=text.lowercase().replace('ё','е').replace('\u00a0',' ').replace('\u202f',' ')
        if (forbidden.containsMatchIn(s)) return null
        val type=when {
            "минимальн" in s || "обязательный платеж" in s -> SignalType.MINIMUM
            "лимит изменен" in s -> SignalType.LIMIT
            "ставка изменена" in s -> SignalType.RATE
            "проценты начислены" in s -> SignalType.INTEREST
            "возврат" in s -> SignalType.REFUND
            "комиссия" in s -> SignalType.FEE
            "снятие" in s -> SignalType.CASH
            "платеж проведен" in s || "погашение выполнено" in s -> SignalType.PAYMENT
            "пополнение" in s -> SignalType.TOP_UP
            "перевод" in s -> SignalType.TRANSFER
            "покупка" in s || "оплата проведена" in s -> SignalType.PURCHASE
            else -> return null
        }
        val value = if(type==SignalType.RATE) Regex("""(\d+(?:[.,]\d{1,2})?)\s*%""").find(s)
            else price.find(s.substringBefore("баланс").substringBefore("доступно"))
        val amount=value?.groupValues?.get(1)?.replace(" ","")?.let(::parseMoney) ?: return null
        if(amount<=0) return null
        val mask=Regex("""[*•]{2,}\s*(\d{4})\b""").find(s)?.groupValues?.get(1)
        return BankSignal(digest("$packageId|$event|$time"),bank,type,time,amount,mask)
    }
}
