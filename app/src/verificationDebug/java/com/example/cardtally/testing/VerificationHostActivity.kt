package com.example.cardtally.testing

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.view.WindowManager

/**
 * Verification-only blank foreground host for backup-db differential diagnostics.
 * It intentionally has no database, SharedPreferences, scheduling, analytics,
 * AI, or production business logic. It only keeps the isolated verification
 * process visibly foreground and the display awake while a test runs.
 */
class VerificationHostActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(View(this))
    }
}
