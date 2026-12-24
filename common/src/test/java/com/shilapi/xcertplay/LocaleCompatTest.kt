package com.shilapi.xcertplay

import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.view.View
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [23, 25], manifest = Config.NONE)
class LocaleCompatTest {
    private fun Configuration.withLocale(locale: Locale): Configuration = apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) setLocales(LocaleList(locale))
        else {
            @Suppress("DEPRECATION")
            setLocale(locale)
        }
    }

    @Test
    fun primaryLocaleAndLanguageTagsFollowTheConfiguration() {
        val locale = Locale.forLanguageTag("zh-TW")
        val configuration = Configuration().withLocale(locale)

        assertEquals(locale, configuration.primaryLocale())
        assertEquals("zh-TW", configuration.languageTags())
    }

    @Test
    fun emptyConfigurationFallsBackWithoutThrowing() {
        val configuration = Configuration()

        assertNotNull(configuration.primaryLocale())
        assertNotNull(configuration.languageTags())
    }

    @Test
    fun interfaceSizeOverrideKeepsTheLocaleAndDirection() {
        val base = Configuration().withLocale(Locale("ar")).apply {
            screenWidthDp = 1280
            screenHeightDp = 720
            smallestScreenWidthDp = 720
            densityDpi = 144
        }

        val override = InterfaceSize.override(base, 150)!!

        assertEquals("ar", override.primaryLocale().language)
        assertEquals(View.LAYOUT_DIRECTION_RTL, override.layoutDirection)
    }
}
