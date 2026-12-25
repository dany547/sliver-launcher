package app.sliver.launcher

import app.sliver.core.model.AppEntry
import app.sliver.core.model.AppKey
import app.sliver.launcher.data.AppSource
import app.sliver.launcher.data.writeFileAtomically
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37])
class DataFixesTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun atomicFileWritesReplacesAndLeavesNoTemporaryFiles() {
        val dir = temp.newFolder("data")
        val target = File(dir, "state.bin")
        writeFileAtomically(target, "first".toByteArray())
        assertEquals("first", target.readText())
        writeFileAtomically(target, "second".toByteArray())
        assertEquals("second", target.readText())
        assertEquals(listOf("state.bin"), dir.list()!!.toList())
    }

    @Test
    fun appListCollectsEagerlyWithoutASubscriberAndPublishesUpdates() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val source = MutableStateFlow(emptyList<AppEntry>())
        val updated = listOf(AppEntry(AppKey("pkg.app", "Main", 0), "App", 1L))
        sliver().appSource = object : AppSource {
            override val apps = source.onStart { started.complete(Unit) }
        }
        val apps = sliver().apps
        withTimeout(5_000) { started.await() }
        source.value = updated
        withTimeout(5_000) {
            while (apps.value != updated) delay(10)
        }
        assertEquals(updated, apps.value)
    }
}
