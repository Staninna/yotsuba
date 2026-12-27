package dev.stan.yotsuba.data.lock

import android.app.Activity
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK
import android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal

/**
 * The phone's own unlock, as the app uses it: any biometric the phone trusts, or its PIN,
 * pattern or password. A phone with no screen lock at all fails [available], and the
 * settings row refuses to turn the lock on rather than lock the user out.
 */
object DeviceUnlock {
    private const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun available(context: Context): Boolean =
        context.getSystemService(BiometricManager::class.java)
            ?.canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /**
     * Shows the system prompt. [onResult] is called once, on the main thread. A cancel by the
     * user is reported apart from a timeout, a lockout or the system dismissing the prompt,
     * because only the user's own cancel should stop the app asking again on the next resume.
     */
    fun prompt(activity: Activity, title: String, onResult: (UnlockResult) -> Unit) {
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                onResult(UnlockResult.PASSED)

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(
                if (errorCode == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED) UnlockResult.CANCELLED
                else UnlockResult.FAILED,
            )
        }
        BiometricPrompt.Builder(activity)
            .setTitle(title)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
            .authenticate(CancellationSignal(), activity.mainExecutor, callback)
    }
}
