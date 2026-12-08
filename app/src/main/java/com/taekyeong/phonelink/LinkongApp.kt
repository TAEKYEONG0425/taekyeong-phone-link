package com.taekyeong.phonelink

import android.app.Application

/**
 * Runs before anything else in every process of this app — the settings screen
 * and the accessibility service alike — and installs [CrashCatcher] first, so
 * even a crash while the app is being built is written down and shown on the
 * next launch instead of disappearing into logcat.
 */
class LinkongApp : Application() {

    override fun onCreate() {
        super.onCreate()
        try {
            CrashCatcher.install(this)
        } catch (ignored: Throwable) {
            // The app must still start even if the black box cannot.
        }
    }
}
