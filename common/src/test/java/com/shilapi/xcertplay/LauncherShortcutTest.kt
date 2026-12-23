package com.shilapi.xcertplay

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherShortcutTest {
    @Test fun launcherErrorsAreNonFatal() {
        assertFalse(LauncherShortcut.safely { throw SecurityException() })
        assertFalse(LauncherShortcut.safely { throw IllegalStateException() })
    }

    @Test fun preserveLauncherResponseWithoutRetrying() {
        var calls = 0
        assertFalse(LauncherShortcut.safely { calls++; false })
        assertTrue(calls == 1)
        assertTrue(LauncherShortcut.safely { true })
    }
}
