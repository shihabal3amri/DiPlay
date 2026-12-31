package com.shilapi.xcertplay.update

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * Debug-only response injection. Release APKs cannot configure it because they are not
 * debuggable and the broadcast receiver that writes the preference exists only in debug builds.
 */
internal object UpdateSecurityMock {
    const val ACTION = "com.shilapi.xcertplay.debug.UPDATE_SECURITY_MOCK"
    const val EXTRA_MODE = "mode"
    private const val PREFERENCES = "diplay_update_security_mock"
    private const val MODE = "mode"
    private val MODES = setOf("off", "blocked", "warning", "no_update")

    fun response(context: Context): String? {
        val app = context.applicationInfo
        if (app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        return when (preferences(context).getString(MODE, null)) {
            "blocked" -> """
                {
                  "schemaVersion": 2,
                  "blocked": true,
                  "notice": $BLOCKED_NOTICE,
                  "update": null
                }
            """.trimIndent()
            "warning" -> """
                {
                  "schemaVersion": 2,
                  "blocked": false,
                  "notice": $WARNING_NOTICE,
                  "update": null
                }
            """.trimIndent()
            "no_update" -> """{"schemaVersion":2,"blocked":false,"notice":null,"update":null}"""
            else -> null
        }
    }

    fun setMode(context: Context, value: String?): Boolean {
        val app = context.applicationInfo
        if (app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return false
        val mode = value?.trim()?.lowercase()
        if (mode !in MODES) return false
        val editor = preferences(context).edit()
        if (mode == "off") editor.remove(MODE) else editor.putString(MODE, mode)
        return editor.commit()
    }

    fun currentMode(context: Context): String? {
        val app = context.applicationInfo
        if (app.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return null
        return preferences(context).getString(MODE, null)
    }

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    private const val BLOCKED_NOTICE = """
        {
          "id": "mock-blocked-signature",
          "title": "你安装的 DiPlay 可能被修改过",
          "message": "你安装的 DiPlay 与官方版本的签名不一致，可能被重新打包或篡改。为避免继续获取不安全版本，更新检查已暂停。请卸载当前 DiPlay，并从 ${com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL} 重新安装官方版本。",
          "severity": "critical",
          "display": "ALWAYS",
          "dismissible": true,
          "action": {"label": "访问官方网站", "url": "${com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL}"}
        }
    """

    private const val WARNING_NOTICE = """
        {
          "id": "mock-warning-signature",
          "title": "你安装的 DiPlay 可能被修改过",
          "message": "你安装的 DiPlay 与官方版本的签名不一致，可能被重新打包或篡改，存在隐私或安全风险。你仍可继续使用，但建议尽快从 ${com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL} 重新安装官方版本。",
          "severity": "warning",
          "display": "ONCE_PER_DAY",
          "dismissible": true,
          "action": {"label": "访问官方网站", "url": "${com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL}"}
        }
    """
}
