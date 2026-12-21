package com.shilapi.xcertplay.vehicle

import android.content.Context
import android.media.MediaRecorder
import android.media.AudioAttributes
import android.os.Build
import org.json.JSONObject
import java.io.File

/**
 * Reads only the public routing sections of Geely's installed CarPlay configuration.
 *
 * This deliberately never opens accessory identities, certificates, or authentication files.  The
 * values are used as hints for the Android audio HAL; the normal DiPlay fallbacks remain in place.
 */
class GeelyFactoryCarPlay private constructor(private val config: JSONObject?) {
    fun microphoneSource(audioType: String, sampleRate: Int, wireless: Boolean): Int? {
        val kind = when (audioType.lowercase()) {
            "speechrecognition" -> "SIRI"
            "telephony" -> when {
                sampleRate <= 8_000 -> "PHONE_NB"
                sampleRate <= 16_000 -> "PHONE_WB"
                sampleRate <= 24_000 -> "PHONE_SWB"
                else -> "PHONE_FB"
            }
            "facetime" -> "FACETIME"
            else -> return null
        }
        val name = "AUDIO_SOURCE_${if (wireless) "WIRELESS_" else ""}CP_$kind"
        return frameworkValue(MediaRecorder.AudioSource::class.java, name)
            ?: config?.optJSONObject("AudioAttrs")?.optJSONObject("AudioSource")
                ?.optInt(name, -1)?.takeIf { it > MediaRecorder.AudioSource.MIC }
    }

    /** Returns the factory usage when it is a real non-media usage, otherwise [fallback]. */
    fun audioUsage(kind: String, fallback: Int): Int {
        val name = "AUDIO_USAGE_CP_$kind"
        frameworkValue(AudioAttributes::class.java, name)?.let { return it }
        return config?.optJSONObject("AudioAttrs")?.optJSONObject("AudioUsage")
            ?.optInt(name, -1)?.takeIf { it > 0 && (kind == "MEDIA" || it != AudioAttributes.USAGE_MEDIA) }
            ?: fallback
    }

    companion object {
        private const val DIRECTORY = "/vendor/etc/carplay"
        private const val CONFIG_LIMIT = 64 * 1024
        private val instance by lazy {
            val json = runCatching {
                val file = File("$DIRECTORY/carplay_config.json")
                if (!file.isFile || file.length() !in 1..CONFIG_LIMIT.toLong()) null else
                    JSONObject(file.inputStream().use { it.readBytes() }.toString(Charsets.UTF_8)).let { raw ->
                        JSONObject().apply {
                            listOf("ManufacturerInfo", "AudioAttrs").forEach { key ->
                                raw.optJSONObject(key)?.let { put(key, it) }
                            }
                        }
                    }
            }.getOrNull()
            GeelyFactoryCarPlay(json)
        }

        fun load(context: Context): GeelyFactoryCarPlay? {
            val identity = "${Build.MANUFACTURER} ${Build.BRAND} ${Build.MODEL} ${Build.PRODUCT} ${Build.DEVICE}"
            val modelMatches = Regex("(?i)(?:^|[^a-z0-9])(?:KX11|FX11|G636|Geely)(?:$|[^a-z0-9])").containsMatchIn(identity)
            val configMatches = instance.config?.optJSONObject("ManufacturerInfo")
                ?.optString("Manufacturer")?.equals("Geely", ignoreCase = true) == true
            val factoryInstalled = listOf("com.ts.carplay", "com.ts.carplay.app", "com.autolink.carplay")
                .any { runCatching { context.packageManager.getApplicationInfo(it, 0) }.isSuccess }
            return instance.takeIf { modelMatches || configMatches || factoryInstalled }
        }

        private fun frameworkValue(type: Class<*>, name: String): Int? =
            runCatching { type.getField(name).getInt(null) }.getOrNull()?.takeIf { it > 0 }
    }
}
