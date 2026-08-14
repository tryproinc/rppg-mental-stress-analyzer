package com.example.hrv

import android.app.Application
import org.opencv.android.OpenCVLoader

class HrvApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        OpenCVLoader.initLocal()
    }
}
