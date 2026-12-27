package com.jaylynnconsulting.videoplayer

import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import org.osmdroid.config.Configuration
import java.io.File

/** Android Auto's way into the map; the manifest says it is a navigation app. */
class MapCarAppService : CarAppService() {
    override fun onCreate() {
        super.onCreate()
        val config = Configuration.getInstance()
        config.load(applicationContext, applicationContext.getSharedPreferences("osmdroid", MODE_PRIVATE))
        // Keep tiles in the app's own folders, so no storage permission is needed.
        val files = File(applicationContext.filesDir, "osmdroid").apply { mkdirs() }
        val tiles = File(applicationContext.cacheDir, "osmdroid-tiles").apply { mkdirs() }
        config.osmdroidBasePath = files
        config.osmdroidTileCache = tiles
        // OpenStreetMap's tile servers ask to know which app is asking; the package name says whose it is.
        config.userAgentValue = "${applicationContext.packageName}/${BuildConfig.VERSION_NAME}"
    }

    override fun createHostValidator(): HostValidator =
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(applicationContext)
                .addAllowedHosts(R.array.hosts_allowlist)
                .build()
        }

    override fun onCreateSession(): Session = MapSession()
}
