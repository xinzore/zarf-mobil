package com.zarf.mail.ui.model

enum class AppLanguage(
    val prefValue: String,
    val languageTag: String?
) {
    SYSTEM("system", null),
    TURKISH("tr", "tr"),
    ENGLISH("en", "en");

    companion object {
        fun fromPref(value: String?): AppLanguage {
            return entries.firstOrNull { it.prefValue == value } ?: SYSTEM
        }
    }
}

