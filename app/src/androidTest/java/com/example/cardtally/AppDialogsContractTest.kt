package com.example.cardtally

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.cardtally.testing.WindowFocusWait
import com.example.cardtally.util.AppDialogs
import com.google.android.material.textfield.TextInputLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDialogsContractTest {
    @Test
    fun singleChoiceCommitsImmediatelyAndMultiChoiceWaitsForConfirm() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var singleResult = -1
                val single = AppDialogs.singleChoice(
                    activity, "Single", listOf("Alpha", "Beta"), 0
                ) { singleResult = it }
                single.show()
                clickText(single.window!!.decorView, "Beta")
                assertEquals(1, singleResult)
                assertFalse(single.isShowing)

                var multiResult: Set<Int>? = null
                val multi = AppDialogs.multiChoice(
                    activity, "Multiple", listOf("Alpha", "Beta"), setOf(0), "Apply"
                ) { multiResult = it }
                multi.show()
                clickText(multi.window!!.decorView, "Beta")
                assertEquals(null, multiResult)
                clickText(multi.window!!.decorView, "Apply")
                assertEquals(setOf(0, 1), multiResult)
                assertFalse(multi.isShowing)
            }
        }
    }

    @Test
    fun themedBuilderKeepsStandardAlertDialogLifecycle() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var confirmed = false
            lateinit var dialog: androidx.appcompat.app.AlertDialog
            scenario.onActivity { activity ->
                dialog = AppDialogs.alertBuilder(activity)
                    .setTitle("Title")
                    .setMessage("Body")
                    .setPositiveButton("OK") { _, _ -> confirmed = true }
                    .create()
                dialog.show()
                assertEquals(
                    "Title",
                    requireNotNull(dialog.findViewById<android.widget.TextView>(
                        androidx.appcompat.R.id.alertTitle
                    )).text.toString()
                )
                clickText(dialog.window!!.decorView, "OK")
            }
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            scenario.onActivity {
                assertTrue(confirmed)
                assertFalse(dialog.isShowing)
            }
        }
    }

    @Test
    fun textInputKeepsInvalidDraftAndButtonOrImeSubmitsOnlyOnce() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            var buttonSubmissions = 0
            lateinit var buttonDialog: androidx.appcompat.app.AlertDialog
            scenario.onActivity { activity ->
                buttonDialog = AppDialogs.textInput(
                    activity, "Input", "Name", "Save", initialValue = "",
                    validate = { if (it.isBlank()) "Required" else null }
                ) { buttonSubmissions++ }
                buttonDialog.show()
            }
            val buttonWindow = WindowFocusWait.waitForFocusedWindowWithText(
                "Input", "text input dialog"
            )
            scenario.onActivity {
                assertTrue(buttonDialog.isShowing)
                assertEquals(buttonWindow.root, buttonDialog.window!!.decorView)
                val decor = buttonDialog.window!!.decorView
                val buttonField = findEditText(decor)
                val inputLayout = findTextInputLayout(decor)
                var ancestor: View? = buttonField.parent as? View
                while (ancestor != null && ancestor !== inputLayout) {
                    ancestor = ancestor.parent as? View
                }
                assertSame(inputLayout, ancestor)
                assertTrue(buttonField.parent is FrameLayout)
                val fieldParams = buttonField.layoutParams as? FrameLayout.LayoutParams
                assertNotNull(fieldParams)
                val params = requireNotNull(fieldParams)
                assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, params.width)
                assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, params.height)
                assertTrue("the onShow listener must focus the field before validation", buttonField.hasFocus())
                assertEquals(null, inputLayout.error)
                val button = buttonDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.performClick()
                assertEquals("Required", findTextInputLayout(decor).error)
                assertEquals(0, buttonSubmissions)
                assertTrue(buttonDialog.isShowing)
                buttonField.setText("Saved")
                assertEquals(null, findTextInputLayout(decor).error)
                button.performClick()
                buttonField.onEditorAction(EditorInfo.IME_ACTION_DONE)
                button.performClick()
                assertEquals(1, buttonSubmissions)
                assertFalse(buttonDialog.isShowing)
            }
            WindowFocusWait.waitForWindowDetached(buttonWindow.root, "text input dialog")

            var imeSubmissions = 0
            lateinit var imeDialog: androidx.appcompat.app.AlertDialog
            scenario.onActivity { activity ->
                imeDialog = AppDialogs.textInput(
                    activity, "Input", "Name", "Save", initialValue = "Ready"
                ) { imeSubmissions++ }
                imeDialog.show()
            }
            val imeWindow = WindowFocusWait.waitForFocusedWindowWithText(
                "Input", "IME text input dialog"
            )
            scenario.onActivity {
                assertTrue(imeDialog.isShowing)
                assertEquals(imeWindow.root, imeDialog.window!!.decorView)
                val decor = imeDialog.window!!.decorView
                val imeField = findEditText(decor)
                val imeInput = findTextInputLayout(decor)
                assertTrue("the onShow listener must focus the field before IME submit", imeField.hasFocus())
                assertFalse(imeInput.isHintEnabled)
                assertEquals("Name", imeField.hint.toString())
                imeField.setText("")
                assertTrue(imeInput.isHintEnabled)
                imeField.setText("Ready")
                assertFalse(imeInput.isHintEnabled)
                imeField.onEditorAction(EditorInfo.IME_ACTION_DONE)
                imeDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
                assertEquals(1, imeSubmissions)
                assertFalse(imeDialog.isShowing)
            }
            WindowFocusWait.waitForWindowDetached(imeWindow.root, "IME text input dialog")

            var unfocusedSubmissions = 0
            lateinit var unfocusedDialog: androidx.appcompat.app.AlertDialog
            scenario.onActivity { activity ->
                unfocusedDialog = AppDialogs.textInput(
                    activity, "Input", "Name", "Save", initialValue = "",
                    validate = { if (it.isBlank()) "Required" else null }
                ) { unfocusedSubmissions++ }
                unfocusedDialog.show()
            }
            val unfocusedWindow = WindowFocusWait.waitForFocusedWindowWithText(
                "Input", "unfocused text input dialog"
            )
            scenario.onActivity {
                assertTrue(unfocusedDialog.isShowing)
                assertEquals(unfocusedWindow.root, unfocusedDialog.window!!.decorView)
                val decor = unfocusedDialog.window!!.decorView
                val field = findEditText(decor)
                field.clearFocus()
                assertFalse("fixture must remove input focus before first save", field.hasFocus())
                val button = unfocusedDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.performClick()
                assertEquals("Required", findTextInputLayout(decor).error)
                assertEquals(0, unfocusedSubmissions)
                assertTrue(unfocusedDialog.isShowing)
                field.setText("Ready")
                assertEquals(null, findTextInputLayout(decor).error)
                button.performClick()
                assertEquals(1, unfocusedSubmissions)
                assertFalse(unfocusedDialog.isShowing)
            }
            WindowFocusWait.waitForWindowDetached(unfocusedWindow.root, "unfocused text input dialog")
        }
    }

    private fun clickText(root: View, value: String) {
        val target = findText(root, value) ?: error("Missing dialog text: $value")
        var clickable: View? = target
        while (clickable != null && !clickable.isClickable) clickable = clickable.parent as? View
        (clickable ?: error("Text has no clickable dialog row: $value")).performClick()
    }

    private fun findText(root: View, value: String): View? {
        if (root is TextView && root.text?.toString() == value) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findText(root.getChildAt(index), value)?.let { return it }
            }
        }
        return null
    }

    private fun findEditText(root: View): EditText {
        if (root is EditText) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                runCatching { findEditText(root.getChildAt(index)) }.getOrNull()?.let { return it }
            }
        }
        error("Missing dialog input")
    }

    private fun findTextInputLayout(root: View): TextInputLayout {
        if (root is TextInputLayout) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                runCatching { findTextInputLayout(root.getChildAt(index)) }.getOrNull()?.let { return it }
            }
        }
        error("Missing text input container")
    }
}
