package com.gcgtracker.app

import android.app.Application

class GcgApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppGraph.init(this)
    }
}
