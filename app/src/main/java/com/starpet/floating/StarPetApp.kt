package com.starpet.floating

import android.app.Application

class StarPetApp : Application() {

    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        installUncaughtExceptionLogger()
    }

    private fun installUncaughtExceptionLogger() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                AppLogger.crash(thread.name, throwable)
            } catch (_: Exception) {
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }
}
