package com.kaungzinhein.tremblay.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.kaungzinhein.tremblay.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
