package com.local.llm

import android.app.Application
import android.util.Log
import com.local.llm.di.ServiceLocator
import com.local.llm.util.CrashHandler

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashHandler.install(this)
        try {
            ServiceLocator.init(this)
        } catch (t: Throwable) {
            Log.e("LocalLLM", "ServiceLocator initialization failed", t)
            throw t
        }
    }
}
