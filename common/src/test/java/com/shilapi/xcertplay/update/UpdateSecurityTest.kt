package com.shilapi.xcertplay.update

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [29])
class UpdateSecurityTest {
    private val application: Application = RuntimeEnvironment.getApplication()

    @After fun clear() = UpdateSecurityNoticeStore.clearForTest(application)

    @Test fun parsesBlockedResponseAndIgnoresAnAccidentalUpdatePayload() {
        val response = UpdateSecurityProtocol.parse("""
            {
              "schemaVersion": 2,
              "blocked": true,
              "notice": ${notice().toJson()},
              "update": {"schemaVersion":1,"version":"9.9.9","versionCode":999}
            }
        """.trimIndent())

        assertNotNull(response)
        assertTrue(response!!.blocked)
        assertEquals("mock-notice", response.notice?.id)
        assertNotNull(response.updateJson)
    }

    @Test fun rejectsUnsafeNoticeActionsAndMalformedResponses() {
        val unsafe = notice().copy(action = UpdateSecurityAction("官网", "https://mgulu.com.evil.example"))
        assertNull(UpdateSecurityProtocol.parse("""
            {"schemaVersion":2,"blocked":false,"notice":${unsafe.toJson()},"update":null}
        """.trimIndent()))
        assertNull(UpdateSecurityProtocol.parse("""{"schemaVersion":1,"blocked":false}"""))
    }

    @Test fun noticeDisplayPolicyIsEnforced() {
        val once = notice().copy(display = UpdateSecurityDisplay.ONCE)
        assertTrue(UpdateSecurityNoticeStore.shouldShow(application, once, 10L))
        UpdateSecurityNoticeStore.markShown(application, once, 10L)
        assertFalse(UpdateSecurityNoticeStore.shouldShow(application, once, 10L))

        val daily = notice().copy(id = "daily", display = UpdateSecurityDisplay.ONCE_PER_DAY)
        assertTrue(UpdateSecurityNoticeStore.shouldShow(application, daily, 10L, 1_000L))
        UpdateSecurityNoticeStore.markShown(application, daily, 10L, 1_000L)
        assertFalse(UpdateSecurityNoticeStore.shouldShow(application, daily, 10L, 2_000L))
        assertTrue(UpdateSecurityNoticeStore.shouldShow(application, daily, 10L, 90_000_000L))

        val perVersion = notice().copy(id = "versioned", display = UpdateSecurityDisplay.ONCE_PER_VERSION)
        UpdateSecurityNoticeStore.markShown(application, perVersion, 10L)
        assertFalse(UpdateSecurityNoticeStore.shouldShow(application, perVersion, 10L))
        assertTrue(UpdateSecurityNoticeStore.shouldShow(application, perVersion, 11L))
    }

    @Test fun pendingNoticeIsConsumedOnlyOnce() {
        UpdateSecurityNoticeStore.savePending(application, notice())

        assertEquals("mock-notice", UpdateSecurityNoticeStore.takePending(application)?.id)
        assertNull(UpdateSecurityNoticeStore.takePending(application))
    }

    private fun notice() = UpdateSecurityNotice(
        id = "mock-notice",
        title = "检测到非官方版本",
        message = "请从官方网站重新安装。",
        severity = "warning",
        display = UpdateSecurityDisplay.ONCE_PER_DAY,
        dismissible = true,
        action = UpdateSecurityAction("访问官方网站", com.shilapi.xcertplay.host.BuildConfig.UPDATE_API_BASE_URL),
    )
}
