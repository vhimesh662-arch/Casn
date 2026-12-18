package com.captionstudio.app

import android.app.Application
import com.captionstudio.data.models.ModelsWorkScheduler

class CaptionStudioApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        ModelsWorkScheduler.scheduleSilentChecks(this)
    }
}
