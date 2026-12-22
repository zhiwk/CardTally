package com.example.cardtally.testing

import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.AnimationUtils
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.platform.view.inspector.WindowInspectorCompat

/**
 * Test-only helpers for targeting a specific dialog/bottom-sheet window after it has
 * actually acquired focus. Espresso's default root matcher can select an unfocused
 * Activity root while a dialog is still becoming focused; these helpers inspect the
 * real attached window hierarchy and never dismiss or mutate a dialog themselves.
 */
internal object WindowFocusWait {
    data class WindowView(val root: View, val view: View)

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun activeWindowRoots(): List<View> {
        return try {
            WindowInspectorCompat.getGlobalWindowViews()
        } catch (error: Exception) {
            throw AssertionError("Unable to inspect active windows", error)
        }
    }

    private fun matchesOnMainThread(text: String): List<WindowView> {
        val matches = mutableListOf<WindowView>()
        for (root in activeWindowRoots()) {
            fun visit(view: View) {
                if (view is TextView && view.text.toString() == text &&
                    view.isShown && view.visibility == View.VISIBLE &&
                    view.width > 0 && view.height > 0) {
                    matches.add(WindowView(root, view))
                }
                if (view is ViewGroup) {
                    for (index in 0 until view.childCount) {
                        visit(view.getChildAt(index))
                    }
                }
            }
            visit(root)
        }
        return matches
    }

    private fun animationDurationMs(animation: Animation?): Long {
        if (animation == null) return 0L
        val own = maxOf(animation.duration, animation.computeDurationHint()).coerceAtLeast(0L)
        if (animation is AnimationSet) {
            return animation.animations.fold(own) { longest, child ->
                maxOf(longest, animationDurationMs(child))
            }
        }
        return own
    }

    /** Reads the window's configured enter animation and returns a bounded wait in ms. */
    private fun enterAnimationWaitMs(root: View): Long {
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return 0L
        var styleRes = params.windowAnimations
        if (styleRes == 0) {
            val theme = root.context.obtainStyledAttributes(intArrayOf(android.R.attr.windowAnimationStyle))
            styleRes = try { theme.getResourceId(0, 0) } finally { theme.recycle() }
        }
        if (styleRes == 0) return 0L
        val typed = root.context.obtainStyledAttributes(styleRes, intArrayOf(android.R.attr.windowEnterAnimation))
        val animationRes = try { typed.getResourceId(0, 0) } finally { typed.recycle() }
        if (animationRes == 0) return 0L
        val animation = try { AnimationUtils.loadAnimation(root.context, animationRes) } catch (_: Exception) { null }
        val duration = animationDurationMs(animation)
        if (duration <= 0L) return 0L
        val scale = try {
            Settings.Global.getFloat(root.context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        } catch (_: Exception) {
            1f
        }
        if (scale <= 0f) return 0L
        return (duration * scale).toLong() + 50L
    }

    private fun windowState(matches: List<WindowView>, roots: List<View>): String {
        val base = "windows=${roots.size} matches=${matches.size}"
        if (matches.size != 1) { return base }
        val root = matches[0].root
        val view = matches[0].view
        return "$base focus=${root.hasWindowFocus()} attached=${root.isAttachedToWindow} " +
            "layoutRequested=${root.isLayoutRequested} viewLaidOut=${view.isLaidOut} " +
            "viewSize=${view.width}x${view.height} animationWait=${enterAnimationWaitMs(root)}ms"
    }

    fun waitForFocusedWindowWithText(
        text: String,
        label: String,
        timeoutMs: Long = 10_000L
    ): WindowView {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        val firstObserved = HashMap<View, Long>()
        var lastState = "no window inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var ready: WindowView? = null
            var state = ""
            instrumentation.runOnMainSync {
                val roots = activeWindowRoots()
                val matches = matchesOnMainThread(text)
                if (matches.size == 1) {
                    val candidate = matches[0]
                    val started = firstObserved.getOrPut(candidate.root) { SystemClock.uptimeMillis() }
                    val elapsed = SystemClock.uptimeMillis() - started
                    val required = enterAnimationWaitMs(candidate.root)
                    state = windowState(matches, roots) +
                        " animationElapsed=${elapsed}/${required}ms"
                    if (candidate.root.hasWindowFocus() &&
                        candidate.root.isAttachedToWindow &&
                        !candidate.root.isLayoutRequested &&
                        candidate.view.isLaidOut &&
                        candidate.view.width > 0 &&
                        candidate.view.height > 0 &&
                        elapsed >= required) {
                        ready = candidate
                    }
                } else {
                    state = windowState(matches, roots)
                }
            }
            if (ready != null) { return ready!! }
            lastState = state
            Thread.sleep(25L)
        }
        throw AssertionError(
            "$label window did not become focused and stable within ${timeoutMs}ms: $lastState"
        )
    }

    fun waitForWindowDetached(root: View, label: String, timeoutMs: Long = 10_000L) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        var lastState = "no window inspected"
        while (SystemClock.uptimeMillis() <= deadline) {
            instrumentation.waitForIdleSync()
            var attached = true
            var focused = false
            instrumentation.runOnMainSync {
                attached = root.isAttachedToWindow
                focused = root.hasWindowFocus()
            }
            if (!attached) { return }
            lastState = "attached=$attached focus=$focused"
            Thread.sleep(25L)
        }
        throw AssertionError(
            "$label window did not detach within ${timeoutMs}ms: $lastState"
        )
    }
}
