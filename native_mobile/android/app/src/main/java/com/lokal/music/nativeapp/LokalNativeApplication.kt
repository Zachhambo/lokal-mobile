package com.lokal.music.nativeapp

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.lokal.music.nativeapp.core.FlutterMigration
import com.lokal.music.nativeapp.core.LocalAudioArtFetcher
import com.lokal.music.nativeapp.core.LokalCoreClient
import com.lokal.music.nativeapp.core.LokalDiagnostics
import com.lokal.music.nativeapp.morneye.MorneyePackages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

class LokalNativeApplication : Application(), ImageLoaderFactory {
    lateinit var core: LokalCoreClient
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val morneye: MorneyePackages by lazy { MorneyePackages(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        LokalDiagnostics.install(this)
        core = LokalCoreClient()
        val dbFile = File(filesDir, "lokal_native.db")
        try {
            core.init(dbFile.absolutePath)
            LokalDiagnostics.info("Core", "Rust core initialized at ${dbFile.name}")
            FlutterMigration.runIfNeeded(applicationContext, core)
        } catch (t: Throwable) {
            LokalDiagnostics.error("Core", "Rust core init failed", t)
            throw t
        }
        appScope.launch {
            runCatching { morneye.syncAndAutoUpdateIfStale() }
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(LocalAudioArtFetcher.Factory(applicationContext))
            }
            .memoryCache {
                MemoryCache.Builder(applicationContext)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_art_cache"))
                    .maxSizeBytes(128L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .build()
    }
}
