package com.robesma.app.voice

import com.robesma.app.AppLanguage

/**
 * Joins room names the way a person would say them.
 *
 * Turkish: "Mutfak", "Mutfak ve Salon", "Mutfak, Salon ve Banyo".
 * English: "Kitchen", "Kitchen and Living room", "Kitchen, Living room and Bathroom".
 */
object RoomNameFormatter {

    fun join(names: List<String>, language: String = AppLanguage.TURKISH): String {
        val conjunction = if (AppLanguage.isTurkish(AppLanguage.normalize(language))) "ve" else "and"
        return when (names.size) {
            0 -> ""
            1 -> names.first()
            2 -> "${names[0]} $conjunction ${names[1]}"
            else -> names.dropLast(1).joinToString(", ") + " $conjunction " + names.last()
        }
    }
}
