package app.tacet.chat.settings

import android.app.Activity
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Lets Android ask for a fingerprint or the phone's PIN. Returns false when the user gives up. */
suspend fun Activity.confirmIdentity(title: String): Boolean = suspendCancellableCoroutine { waiting ->
    val cancel = CancellationSignal()
    waiting.invokeOnCancellation { cancel.cancel() }
    val callback = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
            if (waiting.isActive) waiting.resume(true)
        }

        // A finger that is not recognised does not end up here. Android lets the user try again.
        override fun onAuthenticationError(code: Int, text: CharSequence) {
            if (waiting.isActive) waiting.resume(false)
        }
    }
    BiometricPrompt.Builder(this)
        .setTitle(title)
        .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        .build()
        .authenticate(cancel, mainExecutor, callback)
}
