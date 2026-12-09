package com.example.cardtally

import android.app.Application
import com.example.cardtally.diagnostics.AppDiagnostics

class CardTallyApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AppDiagnostics.initialize(this)
    }
}
