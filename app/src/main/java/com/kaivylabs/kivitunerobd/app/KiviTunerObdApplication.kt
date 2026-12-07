package com.kaivylabs.kivitunerobd.app

import android.app.Application

class KiviTunerObdApplication : Application() {
    // Lazy initialization keeps cold startup free of main-thread disk and radio work.
    val container: AppContainer by lazy { AppContainer(applicationContext) }
}
