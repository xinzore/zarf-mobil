package com.zarf.mail.ui.i18n

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import com.zarf.mail.ui.model.AppLanguage
import java.util.Locale

object LocaleManager {
    private const val PREFS_NAME = "zarf_settings"
    private const val KEY_APP_LANGUAGE = "app_language"

    fun applySavedLocale(context: Context) {
        applyLanguageToContext(context, getSavedLanguage(context))
    }

    fun setAppLanguage(context: Context, language: AppLanguage) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_APP_LANGUAGE, language.prefValue)
            .apply()
        applyLanguageToContext(context, language)
    }

    fun getSavedLanguage(context: Context): AppLanguage {
        val value = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_APP_LANGUAGE, AppLanguage.SYSTEM.prefValue)
        return AppLanguage.fromPref(value)
    }

    fun wrapContext(base: Context): Context {
        val selectedLanguage = getSavedLanguage(base)
        val locale = resolveLocale(selectedLanguage) ?: return base

        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        return base.createConfigurationContext(config)
    }

    private fun applyLanguageToContext(context: Context, language: AppLanguage) {
        val locale = resolveLocale(language)
            ?: Resources.getSystem().configuration.locales.get(0)
            ?: Locale.getDefault()
        Locale.setDefault(locale)

        // Keep current process resources aligned until activity recreation.
        @Suppress("DEPRECATION")
        runCatching {
            val resources = context.resources
            val config = Configuration(resources.configuration)
            config.setLocale(locale)
            config.setLayoutDirection(locale)
            resources.updateConfiguration(config, resources.displayMetrics)
        }
    }

    private fun resolveLocale(language: AppLanguage): Locale? {
        return when (language) {
            AppLanguage.SYSTEM -> null
            AppLanguage.TURKISH -> Locale("tr")
            AppLanguage.ENGLISH -> Locale("en")
        }
    }
}
