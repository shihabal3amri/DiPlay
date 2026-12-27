package com.shilapi.xcertplay.platform

import java.lang.reflect.Method

/**
 * Lazily caches reflection handles for android.os.SystemProperties so repeated
 * firmware-property reads avoid repeated Class.forName/getMethod lookups.
 */
object AndroidSystemProperties {
    private val systemPropertiesClass: Class<*>? by lazy {
        runCatching { Class.forName("android.os.SystemProperties") }.getOrNull()
    }

    private val getSingleArg: Method? by lazy {
        runCatching { systemPropertiesClass?.getMethod("get", String::class.java) }.getOrNull()
    }

    private val getWithDefault: Method? by lazy {
        runCatching {
            systemPropertiesClass?.getMethod("get", String::class.java, String::class.java)
        }.getOrNull()
    }

    fun get(key: String): String =
        runCatching { getSingleArg?.invoke(null, key) as? String }.getOrNull().orEmpty()

    fun get(key: String, defaultValue: String): String =
        runCatching { getWithDefault?.invoke(null, key, defaultValue) as? String }
            .getOrNull() ?: defaultValue

    fun getOrNull(key: String): String? =
        get(key, "").trim().takeIf { it.isNotEmpty() }
}
