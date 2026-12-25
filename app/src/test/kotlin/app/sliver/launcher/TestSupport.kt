package app.sliver.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import app.sliver.core.config.LauncherConfig
import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.data.AppSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import java.io.File
import org.junit.Assert.assertTrue

val AppNames = listOf(
    "Atlas", "Beacon", "Cedar", "Drift Notes", "Ember", "Fathom", "G Maps", "Harbor", "Inkwell",
    "Juniper", "Kite", "Lumen", "Meridian", "Nimbus", "Orchard", "Pebble", "Quill", "Relay",
    "Sundial", "Tundra", "Umber", "Vellum", "Willow", "Yarrow",
)

fun key(name: String) = AppKey("test.${name.lowercase().replace(' ', '_')}", "Main", 0)

val TestApps = AppNames.mapIndexed { index, name -> AppEntry(key(name), name, index.toLong()) }

fun sliver() = RuntimeEnvironment.getApplication() as SliverApp

/** Stores [config], installs invented apps and starts Sliver as the Home app. */
fun startHome(config: LauncherConfig = LauncherConfig(onboarded = true), apps: List<AppEntry> = TestApps): ActivityController<MainActivity> {
    sliver().appSource = object : AppSource {
        override val apps = MutableStateFlow(apps)
    }
    runBlocking { sliver().configStore.update { config.copy(onboarded = true) } }
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    return Robolectric.buildActivity(MainActivity::class.java, intent).setup()
}

/** The configuration and the app list load off the main thread. */
fun ComposeTestRule.awaitTag(tag: String) =
    waitUntil(10_000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

fun ComposeTestRule.awaitText(text: String) =
    waitUntil(10_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

/** Draws the activity over a synthetic wallpaper ([colors] gradient), or as-is when [colors] is null. */
fun ComposeTestRule.captureBitmap(activity: MainActivity, colors: IntArray? = null): Bitmap {
    waitForIdle()
    val view = activity.window.decorView
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (colors != null) {
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, view.width.toFloat(), view.height.toFloat(), colors, null, Shader.TileMode.CLAMP)
        }
        canvas.drawPaint(paint)
    }
    view.draw(canvas)
    return bitmap
}

fun ComposeTestRule.capture(activity: MainActivity, path: String, colors: IntArray? = null) {
    val bitmap = captureBitmap(activity, colors)
    val file = File(path).apply { parentFile!!.mkdirs() }
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    assertTrue("screenshot not written: $file", file.length() > 0)
}
