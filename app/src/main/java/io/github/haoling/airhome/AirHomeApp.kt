package io.github.haoling.airhome

import android.app.Application

class AirHomeApp : Application() {
    lateinit var controller: A01Controller
        private set

    override fun onCreate() {
        super.onCreate()
        controller = A01Controller(this)
    }
}
