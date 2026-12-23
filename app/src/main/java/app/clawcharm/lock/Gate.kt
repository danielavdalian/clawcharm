package app.clawcharm.lock

import android.app.Activity
import android.app.KeyguardManager
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.widget.Toast
import app.clawcharm.petRoster
import app.clawcharm.shared.language.tr

/** Única puerta de entrada a lo que usa la llave de propietario. Una vez dentro no se pide nada más. Sin situación, pide la huella siempre. */
object Gate {
    fun open(a: Activity, title: String, sit: Sit? = null, ok: () -> Unit, no: () -> Unit) {
        if (!Lock.asks(a, sit)) return ok()
        if (!a.getSystemService(KeyguardManager::class.java).isDeviceSecure) {
            Toast.makeText(a, tr("Pon un bloqueo de pantalla en el móvil: sin él no abro a tu agente."), Toast.LENGTH_LONG).show()
            no(); return
        }
        val b = BiometricPrompt.Builder(a).setTitle(title).setSubtitle(petRoster.name())
        if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(
            BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
        else @Suppress("DEPRECATION") b.setDeviceCredentialAllowed(true)
        b.setConfirmationRequired(false)
        b.build().authenticate(CancellationSignal(), a.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult?) { Lock.passed(); ok() }
            override fun onAuthenticationError(code: Int, msg: CharSequence?) = no()
        })
    }
}
