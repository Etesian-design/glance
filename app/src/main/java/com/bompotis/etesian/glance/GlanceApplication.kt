package com.bompotis.etesian.glance

import android.app.Application
import com.bompotis.etesian.controls.EtesianControls

class GlanceApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The N9's switches, check boxes, fields and dialog buttons in every window, in Glance's blue.
        EtesianControls.install(this, getColor(R.color.accent))
    }
}
