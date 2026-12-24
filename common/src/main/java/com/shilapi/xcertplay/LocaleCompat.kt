package com.shilapi.xcertplay

import android.content.res.Configuration
import android.os.Build
import java.util.Locale

/** The primary locale of a configuration; API 23 only has the deprecated single-locale field. */
internal fun Configuration.primaryLocale(): Locale {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val list = locales
        if (list != null && list.size() > 0) {
            val first: Locale? = list[0]
            if (first != null) return first
        }
    }
    @Suppress("DEPRECATION")
    return locale ?: Locale.getDefault()
}

/** BCP-47 language tags for the configuration's locales. */
@Suppress("DEPRECATION")
internal fun Configuration.languageTags(): String {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
        val list = locales
        if (list != null) return list.toLanguageTags()
    }
    return (locale ?: Locale.getDefault()).toLanguageTag()
}
