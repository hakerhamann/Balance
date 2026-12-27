package ru.balance.domain

/** Назначения в старой книге привязаны к месту, а не порядку входа. */
fun Book.familyNames(names: List<String>): Book {
    require(names.toSet() == setOf("Муж","Жена") && names.size == 2)
    if (members == names) return this
    require(members == listOf("Владелец","Участник"))
    return rename(names, members.zip(names).toMap())
}

/** Только предварительный расчёт. При ненулевой версии автоматический перенос исключён. */
fun Book.personalPreview(target: Book, version: Long, owner: String): Book {
    require(version == 0L && target == Book(members = target.members))
    require(target.members.size == 2 && target.members.toSet() == setOf("Муж","Жена"))
    require(owner in target.members && members == listOf("Я") && this != Book())
    return rename(target.members, mapOf("Я" to owner))
}

private fun Book.rename(names: List<String>, mapping: Map<String,String>): Book {
    fun name(value: String) = mapping[value] ?: value
    return copy(members = names,
        entries = entries.map { it.copy(member = name(it.member)) },
        revisions = revisions.map { it.copy(member = name(it.member)) },
        debts = debts.map { it.copy(owner = name(it.owner)) },
        priorTerms = priorTerms.map { it.copy(owner = name(it.owner)) },
        plans = plans.map { it.copy(member = name(it.member)) }).checked()
}
