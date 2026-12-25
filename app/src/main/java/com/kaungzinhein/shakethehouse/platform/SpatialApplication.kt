package com.kaungzinhein.shakethehouse.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.kaungzinhein.shakethehouse.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
