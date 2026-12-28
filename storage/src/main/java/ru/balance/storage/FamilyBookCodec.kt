package ru.balance.storage

import kotlinx.serialization.json.*
import ru.balance.domain.Book

// В протоколе VPS удаление последней записи отличается от пустого снимка.
// Маркеры не являются долгами или проводками и не попадают в расчёты.
internal fun Json.encodeFamilyBook(book: Book): JsonObject {
    val raw=encodeToJsonElement(book).jsonObject
    if (book.removals.isEmpty()) return raw
    val markers=book.removals.map { row ->
        buildJsonObject { put("id",row.id); put("deleted",true) }
    }
    val result=raw.toMutableMap()
    result["debts"]=JsonArray(raw.getValue("debts").jsonArray+markers)
    val origin=book.removals.lastOrNull { it.bank!=null }
    if (book.bankHistory.isEmpty() && origin!=null) {
        result["bankHistory"]=buildJsonObject {
            putJsonArray(origin.id) {
                addJsonObject {
                    put("batch",origin.id)
                    putJsonObject("data") {
                        put("bank",origin.bank!!.name)
                        put("product",origin.product!!.name)
                        put("source",origin.source!!.name)
                        putJsonObject("values") {}
                    }
                }
            }
        }
    }
    return JsonObject(result)
}

internal fun Json.decodeFamilyBook(value: JsonElement): Book {
    val raw=value.jsonObject
    if ("removals" !in raw) return decodeFromJsonElement<Book>(value)
    val ids=raw.getValue("removals").jsonArray.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()
    val result=raw.toMutableMap()
    val (markers,live)=raw.getValue("debts").jsonArray.partition { it.jsonObject["deleted"]==JsonPrimitive(true) }
    require(markers.size==ids.size && markers.map { it.jsonObject.getValue("id").jsonPrimitive.content }.toSet()==ids)
    result["debts"]=JsonArray(live)
    val history=raw["bankHistory"]?.jsonObject.orEmpty()-ids
    if (history.isEmpty()) result.remove("bankHistory") else result["bankHistory"]=JsonObject(history)
    return decodeFromJsonElement<Book>(JsonObject(result)).checked()
}
