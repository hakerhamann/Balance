package ru.balance.domain

import java.time.LocalDate
import java.time.OffsetDateTime
import kotlinx.serialization.json.*

internal fun JsonObject.str(key: String) = get(key)?.jsonPrimitive?.content
internal fun JsonObject.rows(key: String) = get(key)?.jsonArray.orEmpty().map { it.jsonObject }
internal fun JsonObject.num(key: String) = str(key)?.toLong()
internal fun valid(condition: Boolean, field: String) {
    if (!condition) throw ImportConflict("Проверьте поле «$field»")
}

// Читаем только поставляемую схему. Ссылки всегда локальны.
internal object ImportSchema {
    private val schemas by lazy { (1..2).associateWith { version ->
        val stream = checkNotNull(javaClass.getResourceAsStream("/balance-import-v$version.schema.json"))
        Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject
    } }

    fun read(bytes: ByteArray): JsonObject {
        valid(bytes.size in 1..1048576, "размер файла до 1 МБ")
        try {
            val text = bytes.decodeToString(throwOnInvalidSequence = true).removePrefix("\uFEFF")
            guard(text)
            val root = Json.parseToJsonElement(text)
            val schema = schemas[root.jsonObject.str("version")?.toIntOrNull()] ?: throw ImportConflict("Неизвестная версия")
            checkNode(root, schema, "Balance Import", schema)
            return root.jsonObject
        } catch (e: ImportConflict) {
            throw e
        } catch (_: Exception) {
            throw ImportConflict("Повреждён JSON или нарушена кодировка UTF-8")
        }
    }

    // До построения дерева ограничиваем вложенность, отслеживаем даже экранированные дубли ключей.
    private fun guard(text: String) {
        val stack = mutableListOf<MutableSet<String>>()
        var i = 0
        var count = 0
        while (i < text.length) {
            when (text[i++]) {
                '{', '[' -> {
                    valid(stack.size < 12 && ++count <= 5000, "вложенность или число элементов")
                    stack.add(mutableSetOf())
                }
                '}', ']' -> stack.removeAt(stack.lastIndex)
                ',' -> valid(++count <= 50000, "число полей")
                '"' -> {
                    val start = i - 1
                    while (text[i] != '"') {
                        valid(text[i] >= ' ' && i-start <= 1000, "длина или содержимое строки")
                        if (text[i++] == '\\') i++
                    }
                    val end = ++i
                    while (i < text.length && text[i].isWhitespace()) i++
                    if (text.getOrNull(i) == ':') {
                        val key = Json.parseToJsonElement(text.substring(start,end)).jsonPrimitive.content
                        valid(stack.last().add(key), "повтор ключа")
                    }
                }
            }
        }
    }

    private fun checkNode(value: JsonElement, rule: JsonObject, path: String, schema: JsonObject) {
        rule.str("\$ref")?.let {
            return checkNode(value, schema.getValue("\$defs").jsonObject.getValue(it.substringAfterLast('/')).jsonObject, path, schema)
        }
        rule["const"]?.let { return valid(value == it, path) }
        when (rule.str("type")) {
            "object" -> {
                valid(value is JsonObject, path)
                val props = rule.getValue("properties").jsonObject
                for (field in rule.getValue("required").jsonArray) {
                    val key = field.jsonPrimitive.content
                    valid(key in value.jsonObject, "$path.$key")
                }
                value.jsonObject.forEach { (key,v) ->
                    valid(key in props, "$path · неизвестный параметр")
                    checkNode(v, props.getValue(key).jsonObject, "$path.$key", schema)
                }
            }
            "array" -> {
                valid(value is JsonArray && value.size.toLong() in rule.num("minItems")!!..rule.num("maxItems")!!, path)
                value.jsonArray.forEachIndexed { index, v ->
                    checkNode(v, rule.getValue("items").jsonObject, "$path[${index+1}]", schema)
                }
            }
            "integer" -> valid(value is JsonPrimitive && !value.isString &&
                value.content.matches(Regex("0|[1-9][0-9]{0,14}")) &&
                value.content.toLong() in rule.num("minimum")!!..rule.num("maximum")!!, path)
            "boolean" -> valid(value is JsonPrimitive && !value.isString && value.booleanOrNull != null, path)
            "string" -> {
                valid(value is JsonPrimitive && value.isString, path)
                val s = value.jsonPrimitive.content
                valid(s.isNotBlank() && s.length <= (rule.num("maxLength") ?: 160L) &&
                    rule["enum"]?.jsonArray?.contains(value) != false &&
                    rule.str("pattern")?.let { Regex(it).matches(s) } != false, path)
                when (rule.str("format")) {
                    "date" -> valid(runCatching { LocalDate.parse(s) }.isSuccess, path)
                    "date-time" -> valid(runCatching { OffsetDateTime.parse(s) }.isSuccess, path)
                }
                // Идентификатор партии сверяется с UUID существующего импорта.
                val batch = path.endsWith(".baseBatch") && runCatching { java.util.UUID.fromString(s).toString()==s }.getOrDefault(false)
                valid(batch || !Regex("(?:[0-9][ -]?){13}").containsMatchIn(s), "$path · уберите полные номера")
            }
            else -> error("Неизвестный тип схемы")
        }
    }
}
