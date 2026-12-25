package app.sliver.launcher.data

import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.sliver.core.config.WallpaperTarget
import java.io.File
import java.time.ZoneId
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlin.random.Random

data class WallpaperScreen(val width: Int, val height: Int)

enum class WallpaperConnection { OFFLINE, METERED, UNMETERED }

fun interface WallpaperConnectivity {
    fun current(): WallpaperConnection
}

/** Every side effect the wallpaper engine needs, replaceable in tests. */
data class WallpaperDeps(
    val transport: WallpaperTransport,
    val clock: () -> Long,
    val zone: ZoneId,
    val connectivity: WallpaperConnectivity,
    val screen: () -> WallpaperScreen,
    val setWallpaper: (Bitmap, WallpaperTarget) -> Unit,
    val folder: WallpaperFolder,
    val baseDir: File,
    val debounceMs: Long,
    val systemDark: () -> Boolean,
    val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    val random: Random = Random.Default,
    val wallpaperIdentity: (() -> String?)? = null,
) {
    companion object {
        fun system(context: Context): WallpaperDeps {
            val app = context.applicationContext
            return WallpaperDeps(
                transport = HttpWallpaperTransport(),
                clock = { System.currentTimeMillis() },
                zone = ZoneId.systemDefault(),
                connectivity = WallpaperConnectivity { connection(app) },
                screen = { screenSize(app) },
                setWallpaper = { bitmap, target -> WallpaperImages.apply(app, bitmap, target) },
                folder = DocumentFolderReader(app.contentResolver),
                baseDir = File(app.filesDir, "wallpaper"),
                debounceMs = 1000L,
                systemDark = {
                    val mode = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                    mode == Configuration.UI_MODE_NIGHT_YES
                },
                dispatcher = Dispatchers.IO,
                wallpaperIdentity = {
                    val manager = WallpaperManager.getInstance(app)
                    val home = manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)
                    val lock = manager.getWallpaperId(WallpaperManager.FLAG_LOCK)
                    "$home:$lock".takeIf { home > 0 || lock > 0 }
                },
            )
        }

        private fun connection(context: Context): WallpaperConnection {
            val manager = context.getSystemService(ConnectivityManager::class.java)
                ?: return WallpaperConnection.OFFLINE
            val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
                ?: return WallpaperConnection.OFFLINE
            if (!capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return WallpaperConnection.OFFLINE
            }
            return if (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                WallpaperConnection.UNMETERED
            } else {
                WallpaperConnection.METERED
            }
        }

        private fun screenSize(context: Context): WallpaperScreen {
            val metrics = context.resources.displayMetrics
            val width = metrics.widthPixels.coerceAtLeast(1)
            val height = metrics.heightPixels.coerceAtLeast(1)
            return WallpaperScreen(minOf(width, height), maxOf(width, height))
        }
    }
}
