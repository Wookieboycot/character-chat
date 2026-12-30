package io.github.wookieboycot.characterchat

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager.Authenticators
import android.hardware.biometrics.BiometricPrompt
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.Gravity

/** Whether the app has to be unlocked first. It uses the phone's own fingerprint, face or screen lock, so there is no extra password. */
class Lock(private val app: App) {
    private var unlocked = false
    private var left = 0L
    fun possible() = app.getSystemService(KeyguardManager::class.java).isDeviceSecure
    val on get() = app.prefs.lock && possible()
    val open get() = unlocked || !on

    /** Android also closes a screen to build it again, and [rebuilding] says so. That isn't leaving. */
    fun leaving(rebuilding: Boolean) { left = if (rebuilding) 0 else SystemClock.elapsedRealtime() }
    fun coming() { if (unlocked && left > 0 && SystemClock.elapsedRealtime() - left >= app.prefs.lockAfter * 60_000L) unlocked = false }
    fun unlock() { unlocked = true; left = 0; app.changed() }
}

/** Covers everything until the person is recognized. */
class LockActivity : Activity() {
    private var cancel: CancellationSignal? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val look = Look(this)
        show(column(this).apply {
            gravity = Gravity.CENTER; setPadding(dp(32), 0, dp(32), 0)
            addView(label("Character Chat is locked", 22, look.text, true).apply { gravity = Gravity.CENTER })
            addView(button("Unlock", look, true) { prompt() }, lp(dp(200), WRAP, top = dp(24)))
        }, look)
        onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { moveTaskToBack(true) }
        if (saved == null) prompt()
    }
    override fun onResume() { super.onResume(); if (app.lock.open) finish() }
    override fun onDestroy() { super.onDestroy(); cancel?.cancel() }

    private fun prompt() {
        cancel?.cancel()
        val c = CancellationSignal().also { cancel = it }
        BiometricPrompt.Builder(this).setTitle("Unlock Character Chat").setAllowedAuthenticators(Authenticators.BIOMETRIC_WEAK or Authenticators.DEVICE_CREDENTIAL).build()
            .authenticate(c, mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { app.lock.unlock(); finish() }
            })
    }
}
