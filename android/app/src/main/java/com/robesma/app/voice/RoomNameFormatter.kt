package com.robesma.app.voice

/**
 * Joins room names the way a person would say them in Turkish.
 *
 * Examples: "Mutfak", "Mutfak ve Salon", "Mutfak, Salon ve Banyo".
 */
object RoomNameFormatter {

    fun join(names: List<String>): String = when (names.size) {
        0 -> ""
        1 -> names.first()
        2 -> "${names[0]} ve ${names[1]}"
        else -> names.dropLast(1).joinToString(", ") + " ve " + names.last()
    }
}
