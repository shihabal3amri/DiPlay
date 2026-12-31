package com.shilapi.xcertplay.feedback

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import com.shilapi.xcertplay.host.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FeedbackDescriptionActivityTest {
    @Test
    fun sendWithoutDescriptionOpensRequiredEditor() {
        val context: Context = RuntimeEnvironment.getApplication()
        val intent = FeedbackActivity.intent(context, FeedbackCategory.NAVIGATION)
        val controller = Robolectric.buildActivity(FeedbackActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
            assertTrue(views.any { it.text.toString() == activity.getString(R.string.feedback_description_required_action) })
            views.single {
                it.isClickable && it.text.toString() == activity.getString(R.string.feedback_send_short)
            }.performClick()

            val started = shadowOf(activity).nextStartedActivityForResult
            assertEquals(FeedbackDescriptionActivity::class.java.name, started.intent.component?.className)
            assertTrue(FeedbackOutbox.pending(activity).isEmpty())
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun editorRejectsWhitespaceAndReturnsTrimmedDescription() {
        val context: Context = RuntimeEnvironment.getApplication()
        val intent = FeedbackDescriptionActivity.intent(context, "")
        val controller = Robolectric.buildActivity(FeedbackDescriptionActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val views = descendants(activity.window.decorView).filterIsInstance<TextView>().toList()
            val input = views.filterIsInstance<EditText>().single()
            val done = views.single {
                it.isClickable && it.text.toString() == activity.getString(R.string.feedback_done)
            }

            input.setText(" \n\t ")
            done.performClick()
            assertFalse(activity.isFinishing)
            assertEquals(activity.getString(R.string.feedback_description_required), input.error.toString())

            input.setText("  高德导航不显示 HUD  ")
            done.performClick()
            assertTrue(activity.isFinishing)
            val result = shadowOf(activity)
            assertEquals(Activity.RESULT_OK, result.resultCode)
            assertEquals("高德导航不显示 HUD", result.resultIntent.getStringExtra(FeedbackDescriptionActivity.EXTRA_TEXT))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) yieldAll(descendants(view.getChildAt(index)))
        }
    }
}
