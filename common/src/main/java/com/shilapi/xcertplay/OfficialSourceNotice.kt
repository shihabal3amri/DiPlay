package com.shilapi.xcertplay

import android.content.Context

/** Shows the official-source warning until the user explicitly suppresses it forever. */
object OfficialSourceNotice {
    private const val PREFS = "diplay"
    private const val KEY_NEVER_AGAIN = "official_source_notice_never"
    @Volatile private var shownThisProcess = false

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun shouldShow(context: Context): Boolean =
        !shownThisProcess && !prefs(context).getBoolean(KEY_NEVER_AGAIN, false)

    fun markShownThisProcess() {
        shownThisProcess = true
    }

    fun dismiss(context: Context, neverAgain: Boolean) {
        prefs(context).edit().remove("official_source_notice_dismissed_version").also { editor ->
            if (neverAgain) editor.putBoolean(KEY_NEVER_AGAIN, true)
            else editor.remove(KEY_NEVER_AGAIN)
        }.apply()
    }
}
