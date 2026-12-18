package com.school.omrscanner

import android.app.Application
import android.os.Build
import com.school.omrscanner.util.AppLogger

/**
 * Application entry point for Pom Grade.
 * Initializes global diagnostic logging & uncaught exception handler on launch.
 *
 * Credit: จัดทำโดย ครูสุวรรณษา เดชรักษา
 */
class PomGradeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLogger.init(this)
        AppLogger.i(
            "App",
            "Pom Grade started | Device=${Build.MANUFACTURER} ${Build.MODEL} | SDK=${Build.VERSION.SDK_INT}"
        )
    }
}
