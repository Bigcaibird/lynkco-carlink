package com.lynkco.carlink

import android.app.Application
import com.lynkco.carlink.carlink.CarLinkManager
import com.lynkco.carlink.cluster.ClusterMapController
import com.lynkco.carlink.config.CarLinkPrefs
import com.lynkco.carlink.diagnostics.DiagnosticLogger

class LynkcoCarLinkApp : Application() {

    lateinit var prefs: CarLinkPrefs
        private set

    lateinit var carLinkManager: CarLinkManager
        private set

    lateinit var clusterController: ClusterMapController
        private set

    override fun onCreate() {
        super.onCreate()
        app = this
        DiagnosticLogger.init(this)
        prefs = CarLinkPrefs(this)
        carLinkManager = CarLinkManager(this, prefs)
        clusterController = ClusterMapController(this, prefs, carLinkManager)
        carLinkManager.clusterController = clusterController
    }

    companion object {
        @Volatile
        lateinit var app: LynkcoCarLinkApp
            private set
    }
}
