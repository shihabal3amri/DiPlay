package com.shilapi.xcertplay.update

import android.content.Context
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import org.json.JSONObject

internal enum class UpdateSecurityTrust(val wireName: String) {
    OFFICIAL("official"),
    UNKNOWN("unknown"),
    UNTRUSTED("untrusted"),
}

internal enum class UpdateSecurityDisplay {
    ALWAYS,
    ONCE,
    ONCE_PER_DAY,
    ONCE_PER_VERSION,
}

internal data class UpdateSecurityAction(
    val label: String,
    val url: String,
)

internal data class UpdateSecurityNotice(
    val id: String,
    val title: String,
    val message: String,
    val severity: String,
    val display: UpdateSecurityDisplay,
    val dismissible: Boolean,
    val action: UpdateSecurityAction? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("message", message)
        put("severity", severity)
        put("display", display.name)
        put("dismissible", dismissible)
        action?.let {
            put("action", JSONObject().put("label", it.label).put("url", it.url))
        }
    }

    companion object {
        fun parse(value: JSONObject): UpdateSecurityNotice? {
            val id = value.optString("id").trim()
            val title = value.optString("title").trim()
            val message = value.optString("message").trim()
            val severity = value.optString("severity").trim()
            val display = runCatching {
                UpdateSecurityDisplay.valueOf(value.optString("display"))
            }.getOrNull()
            if (!ID.matches(id) || title.isEmpty() || title.length > MAX_TITLE_CHARS ||
                message.isEmpty() || message.length > MAX_MESSAGE_CHARS ||
                severity !in SEVERITIES || display == null || !value.has("dismissible") ||
                value.opt("dismissible") !is Boolean) {
                return null
            }
            val actionValue = value.opt("action")
            val action = when {
                actionValue == null || actionValue == JSONObject.NULL -> null
                actionValue is JSONObject -> {
                    val label = actionValue.optString("label").trim()
                    val url = actionValue.optString("url").trim()
                    if (label.isEmpty() || label.length > MAX_ACTION_LABEL_CHARS ||
                        !allowedActionUrl(url)) {
                        return null
                    }
                    UpdateSecurityAction(label, url)
                }
                else -> return null
            }
            return UpdateSecurityNotice(
                id = id,
                title = title,
                message = message,
                severity = severity,
                display = display,
                dismissible = value.optBoolean("dismissible"),
                action = action,
            )
        }
    }
}

internal data class UpdateSecurityServerResponse(
    val blocked: Boolean,
    val notice: UpdateSecurityNotice?,
    val updateJson: String?,
)

internal object UpdateSecurityProtocol {
    fun parse(json: String): UpdateSecurityServerResponse? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.optInt("schemaVersion") != 2 || !root.has("blocked") ||
            root.opt("blocked") !is Boolean) {
            return null
        }
        val noticeValue = root.opt("notice")
        val notice = when {
            noticeValue == null || noticeValue == JSONObject.NULL -> null
            noticeValue is JSONObject -> UpdateSecurityNotice.parse(noticeValue) ?: return null
            else -> return null
        }
        val updateValue = root.opt("update")
        val updateJson = when {
            updateValue == null || updateValue == JSONObject.NULL -> null
            updateValue is JSONObject -> updateValue.toString()
            else -> return null
        }
        return UpdateSecurityServerResponse(
            blocked = root.optBoolean("blocked"),
            notice = notice,
            updateJson = updateJson,
        )
    }

}

internal object UpdateSecurityNoticeStore {
    private const val PREFERENCES = "diplay_update_security_v1"
    private const val PENDING = "pending"
    private const val ONCE_PREFIX = "shown_once:"
    private const val DAY_PREFIX = "shown_day:"
    private const val VERSION_PREFIX = "shown_version:"

    private fun preferences(context: Context) =
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    @Synchronized
    fun savePending(context: Context, notice: UpdateSecurityNotice?) {
        val editor = preferences(context).edit()
        if (notice == null) editor.remove(PENDING) else editor.putString(PENDING, notice.toJson().toString())
        editor.commit()
    }

    @Synchronized
    fun takePending(context: Context): UpdateSecurityNotice? {
        val values = preferences(context)
        val raw = values.getString(PENDING, null) ?: return null
        values.edit().remove(PENDING).commit()
        return runCatching { UpdateSecurityNotice.parse(JSONObject(raw)) }.getOrNull()
    }

    @Synchronized
    fun shouldShow(
        context: Context,
        notice: UpdateSecurityNotice,
        versionCode: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        val values = preferences(context)
        return when (notice.display) {
            UpdateSecurityDisplay.ALWAYS -> true
            UpdateSecurityDisplay.ONCE -> !values.getBoolean(ONCE_PREFIX + notice.id, false)
            UpdateSecurityDisplay.ONCE_PER_DAY ->
                values.getString(DAY_PREFIX + notice.id, null) != dayKey(nowMillis)
            UpdateSecurityDisplay.ONCE_PER_VERSION ->
                !values.getBoolean("$VERSION_PREFIX${notice.id}:$versionCode", false)
        }
    }

    @Synchronized
    fun markShown(
        context: Context,
        notice: UpdateSecurityNotice,
        versionCode: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val editor = preferences(context).edit()
        when (notice.display) {
            UpdateSecurityDisplay.ALWAYS -> Unit
            UpdateSecurityDisplay.ONCE -> editor.putBoolean(ONCE_PREFIX + notice.id, true)
            UpdateSecurityDisplay.ONCE_PER_DAY ->
                editor.putString(DAY_PREFIX + notice.id, dayKey(nowMillis))
            UpdateSecurityDisplay.ONCE_PER_VERSION ->
                editor.putBoolean("$VERSION_PREFIX${notice.id}:$versionCode", true)
        }
        editor.commit()
    }

    internal fun clearForTest(context: Context) {
        preferences(context).edit().clear().commit()
    }

    private fun dayKey(nowMillis: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getDefault()
        }.format(Date(nowMillis))
}

private val ID = Regex("^[a-z0-9][a-z0-9-]{0,63}$")
private val SEVERITIES = setOf("info", "warning", "critical")
private const val MAX_TITLE_CHARS = 200
private const val MAX_MESSAGE_CHARS = 4_000
private const val MAX_ACTION_LABEL_CHARS = 80

private fun allowedActionUrl(value: String): Boolean = try {
    val url = URI(value)
    val host = url.host?.lowercase() ?: return false
    url.scheme.equals("https", ignoreCase = true) &&
        url.userInfo == null &&
        url.port == -1 && host == URI(com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL).host.lowercase()
} catch (_: Exception) {
    false
}
