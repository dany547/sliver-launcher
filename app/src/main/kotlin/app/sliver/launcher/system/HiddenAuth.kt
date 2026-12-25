package app.sliver.launcher.system

import android.app.KeyguardManager
import androidx.annotation.MainThread
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import app.sliver.launcher.R

@MainThread
class HiddenAuth(private val activity: FragmentActivity, private val onResult: (Result) -> Unit) {
    enum class Result { Authenticated, NoScreenLock, Cancelled, Failed }

    private val keyguard = activity.getSystemService(KeyguardManager::class.java)
    private val fragments = activity.supportFragmentManager
    private var request: Request? = null
    private val promptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle(activity.getString(R.string.hidden_auth_title))
        .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
        .build()

    init {
        fragments.findFragmentByTag(PROMPT_HOST)?.let { host ->
            val state = ViewModelProvider(host)[PromptState::class.java]
            // Reattach across configuration changes, but fail closed after process death.
            if (state.active) request = Request(host, state) else remove(host)
        }
    }

    fun authenticate() {
        if (request != null) return
        if (keyguard == null || fragments.isStateSaved) {
            onResult(Result.Failed)
        } else if (!keyguard.isDeviceSecure) {
            onResult(Result.NoScreenLock)
        } else {
            // BiometricPrompt instances on the same host share a callback. Give each
            // request its own host so a detached credential task cannot answer a retry.
            val host = Fragment()
            fragments.beginTransaction().add(host, PROMPT_HOST).commitNow()
            val state = ViewModelProvider(host)[PromptState::class.java]
            state.active = true
            val next = Request(host, state)
            request = next
            next.prompt.authenticate(promptInfo)
        }
    }

    fun cancel() {
        val current = request ?: return
        retire(current)
        current.prompt.cancelAuthentication()
    }

    private fun retire(current: Request) {
        current.state.active = false
        request = null
        remove(current.host)
    }

    private fun remove(host: Fragment) {
        fragments.beginTransaction().remove(host).commitAllowingStateLoss()
    }

    private inner class Request(val host: Fragment, val state: PromptState) {
        val prompt = BiometricPrompt(host, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                complete(Result.Authenticated)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                complete(when (errorCode) {
                    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> Result.NoScreenLock
                    BiometricPrompt.ERROR_CANCELED, BiometricPrompt.ERROR_USER_CANCELED,
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON -> Result.Cancelled
                    else -> Result.Failed
                })
            }
        })

        private fun complete(result: Result) {
            if (request !== this || !state.active || !host.isAdded || activity.isDestroyed) return
            retire(this)
            onResult(result)
        }
    }

    internal class PromptState : ViewModel() {
        var active = false
    }

    private companion object {
        const val PROMPT_HOST = "sliver.hiddenAuth.prompt"
    }
}
