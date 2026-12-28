package com.bompotis.etesian.glance

import android.app.Activity
import android.os.Build
import android.window.OnBackInvokedDispatcher

/**
 * Back for a page that has something of its own to go back from. An app made for Android 16 or later is no longer
 * told through onBackPressed(): without this the page closed at once. Before Android 13 onBackPressed() is still it.
 */
object Back {
    fun on(activity: Activity, back: () -> Unit) {
        if (Build.VERSION.SDK_INT >= 33) {
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
    }
}
