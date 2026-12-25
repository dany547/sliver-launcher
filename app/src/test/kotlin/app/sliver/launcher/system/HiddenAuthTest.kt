package app.sliver.launcher.system

import android.app.Activity
import android.app.KeyguardManager
import android.os.Looper
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28, 29])
class HiddenAuthTest {
    @Test fun noScreenLockIsNotAnAuthenticationSuccess() {
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            val results = mutableListOf<HiddenAuth.Result>()
            HiddenAuth(activity) { results.add(it) }.authenticate()
            assertEquals(listOf(HiddenAuth.Result.NoScreenLock), results)
        }
    }

    @Test
    @Config(sdk = [29])
    fun cancelledCredentialResultCannotCompleteARetry() {
        Robolectric.buildActivity(FragmentActivity::class.java).use { controller ->
            val activity = controller.setup().get()
            val activityShadow = shadowOf(activity)
            shadowOf(activity.getSystemService(KeyguardManager::class.java)!!).setIsDeviceSecure(true)
            val results = mutableListOf<HiddenAuth.Result>()
            val auth = HiddenAuth(activity) { results.add(it) }

            auth.authenticate()
            val cancelledCode = activityShadow.nextStartedActivityForResult.requestCode
            auth.authenticate()
            assertNull(activityShadow.nextStartedActivityForResult)
            auth.cancel()
            auth.cancel()
            assertTrue(results.isEmpty())

            auth.authenticate()
            val activeCode = activityShadow.nextStartedActivityForResult.requestCode
            assertNotEquals(cancelledCode, activeCode)
            activity.activityResultRegistry.dispatchResult(cancelledCode, Activity.RESULT_OK, null)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(results.isEmpty())

            activity.activityResultRegistry.dispatchResult(activeCode, Activity.RESULT_OK, null)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(HiddenAuth.Result.Authenticated), results)
        }
    }
}
