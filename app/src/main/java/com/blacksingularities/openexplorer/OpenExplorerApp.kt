package com.blacksingularities.openexplorer

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import com.blacksingularities.openexplorer.browser.AdBlocker
import com.blacksingularities.openexplorer.data.Settings
import com.blacksingularities.openexplorer.data.Store

class OpenExplorerApp : Application(), ImageLoaderFactory {
    lateinit var settings: Settings
        private set
    lateinit var store: Store
        private set
    lateinit var adBlocker: AdBlocker
        private set

    /** Menedżer haseł (plik zaszyfrowany kluczem z Android Keystore), wczytywany przy pierwszym użyciu. */
    val passwords: com.blacksingularities.openexplorer.data.PasswordStore by lazy {
        com.blacksingularities.openexplorer.data.PasswordStore(this)
    }

    /** Jedna instancja aktualizatora dla interfejsu, zadania w tle i odbiornika instalacji. */
    val updater: com.blacksingularities.openexplorer.update.Updater by lazy {
        com.blacksingularities.openexplorer.update.Updater(this)
    }

    val fullBackup by lazy { com.blacksingularities.openexplorer.data.FullBackup(settings, store, passwords) }

    /** Codzienna zaszyfrowana kopia w folderze użytkownika. */
    val autoBackup by lazy { com.blacksingularities.openexplorer.data.AutoBackup(this) { fullBackup } }

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        store = Store(this)
        adBlocker = AdBlocker(this)
        com.blacksingularities.openexplorer.update.UpdateWorker.schedule(this)
        com.blacksingularities.openexplorer.browser.FiltersWorker.schedule(this)
        AppShortcuts.publish(this)
        downloadEngine.restore()
        com.blacksingularities.openexplorer.data.SiteIcons.removeLegacyCache(this)
    }

    /** Własne pobieranie plików (postęp, pauza, wznawianie) – działa też bez otwartego okna. */
    val downloadEngine: com.blacksingularities.openexplorer.browser.DownloadEngine by lazy {
        com.blacksingularities.openexplorer.browser.DownloadEngine(this)
    }

    /** Logo kafelków trzymane w pamięci podręcznej na dysku – strona startowa działa bez sieci. */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .diskCache { DiskCache.Builder().directory(cacheDir.resolve("tile-logos")).maxSizeBytes(32L * 1024 * 1024).build() }
        .respectCacheHeaders(false)
        .crossfade(true)
        .build()
}
