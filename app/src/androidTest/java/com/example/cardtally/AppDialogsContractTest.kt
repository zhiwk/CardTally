package com.example.cardtally

import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.cardtally.util.AppDialogs
import com.google.android.material.textfield.TextInputLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
            scenario.onActivity { activity ->
                var confirmed = false
                val dialog = AppDialogs.alertBuilder(activity)
                    .setTitle("Title")
                    .setMessage("Body")
                    .setPositiveButton("OK") { _, _ -> confirmed = true }
                    .create()
                assertEquals("Title", dialog.title.toString())
                dialog.show()
                clickText(dialog.window!!.decorView, "OK")
                assertTrue(confirmed)
                assertFalse(dialog.isShowing)
            }
        }
    }

    @Test
    fun textInputKeepsInvalidDraftAndButtonOrImeSubmitsOnlyOnce() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                var buttonSubmissions = 0
                val buttonDialog = AppDialogs.textInput(
                    activity, "Input", "Name", "Save", initialValue = "",
                    validate = { if (it.isBlank()) "Required" else null }
                ) { buttonSubmissions++ }
                buttonDialog.show()
                val buttonField = findEditText(buttonDialog.window!!.decorView)
                val button = buttonDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                button.performClick()
                assertEquals("Required", findTextInputLayout(buttonDialog.window!!.decorView).error)
                assertEquals(0, buttonSubmissions)
                assertTrue(buttonDialog.isShowing)
                buttonField.setText("Saved")
                assertEquals(null, findTextInputLayout(buttonDialog.window!!.decorView).error)
                button.performClick()
                buttonField.onEditorAction(EditorInfo.IME_ACTION_DONE)
                button.performClick()
                assertEquals(1, buttonSubmissions)
                assertFalse(buttonDialog.isShowing)

                var imeSubmissions = 0
                val imeDialog = AppDialogs.textInput(
                    activity, "Input", "Name", "Save", initialValue = "Ready"
                ) { imeSubmissions++ }
                imeDialog.show()
                val imeField = findEditText(imeDialog.window!!.decorView)
                imeField.onEditorAction(EditorInfo.IME_ACTION_DONE)
                imeDialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).performClick()
                assertEquals(1, imeSubmissions)
                assertFalse(imeDialog.isShowing)
            }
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
