package com.earendil.todonotes.data.repo

/**
 * Was beim Abhaken einer wiederkehrenden Aufgabe als Nächstes kommt.
 *
 * @param dueAt nächster Termin
 * @param rule  Regel für die Folgeaufgabe, ein Limit (COUNT) ist heruntergezählt
 */
data class FollowUp(val dueAt: Long, val rule: String)

private val COUNT = Regex("(?i)\\bCOUNT=(\\d+)")

/**
 * Null, wenn die Wiederholung zu Ende ist. Beim Limit zählt nicht nur das
 * Abhaken selbst, sondern jeder Termin bis zum nächsten: wer einen Tag vergisst,
 * hat ihn damit verbraucht.
 */
fun followUp(rrule: String, dueAt: Long?, now: Long): FollowUp? {
    val next = RecurrenceEngine.nextOccurrence(rrule, dueAt, now) ?: return null
    val count = COUNT.find(rrule)?.groupValues?.get(1)?.toIntOrNull() ?: return FollowUp(next, rrule)

    // Ohne Limit zählen, sonst endet die Suche am alten Limit.
    val unlimited = rrule.split(";").filterNot { it.trim().startsWith("COUNT=", ignoreCase = true) }
        .joinToString(";")
    var used = 1 // der abgehakte Termin
    var at = dueAt ?: now
    while (used < count) {
        val following = RecurrenceEngine.nextOccurrence(unlimited, at, at) ?: break
        if (following >= next) break
        at = following
        used++
    }
    val left = count - used
    return if (left > 0) FollowUp(next, rrule.replace(COUNT, "COUNT=$left")) else null
}

private val SERIES = Regex("~(\\d+)$")

/**
 * Id der Folgeaufgabe, aus der Id der abgehakten abgeleitet. Haken zwei Geräte
 * (oder Vollbild und Benachrichtigung) dieselbe Aufgabe ab, entsteht so ein und
 * dieselbe Folgeaufgabe statt zweier.
 */
fun followUpId(id: String): String {
    val step = SERIES.find(id) ?: return "$id~1"
    return id.substring(0, step.range.first) + "~" + (step.groupValues[1].toLong() + 1)
}
