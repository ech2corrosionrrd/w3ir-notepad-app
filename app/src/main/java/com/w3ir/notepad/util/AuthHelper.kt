package com.w3ir.notepad.util

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import com.w3ir.notepad.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

object AuthHelper {

    private const val AUTHENTICATORS =
        BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL

    /** Device biometrics or screen lock (PIN/pattern/password) is set up. */
    fun isSystemAuthAvailable(context: Context): Boolean =
        BiometricManager.from(context).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    /** Some way to authenticate exists, so locking actually protects something. */
    fun isAvailable(context: Context, prefs: PrefsManager): Boolean =
        isSystemAuthAvailable(context) || prefs.hasPin()

    /**
     * Prompts for device biometrics/credential, falling back to the in-app PIN.
     * If no method is configured at all, succeeds immediately (the UI refuses to enable
     * locks in that state, so this only happens after the user removed their screen lock).
     */
    fun authenticate(
        activity: FragmentActivity,
        prefs: PrefsManager,
        title: String = activity.getString(R.string.auth_title),
        subtitle: String = activity.getString(R.string.auth_subtitle),
        onSuccess: () -> Unit,
        onCancel: () -> Unit = {}
    ) {
        if (!activity.isAlive()) return
        when {
            prefs.preferAppPin -> showPinDialog(activity, prefs, onSuccess, onCancel)
            isSystemAuthAvailable(activity) -> showSystemPrompt(activity, prefs, title, subtitle, onSuccess, onCancel)
            prefs.hasPin() -> showPinDialog(activity, prefs, onSuccess, onCancel)
            else -> onSuccess()
        }
    }

    private fun showSystemPrompt(
        activity: FragmentActivity,
        prefs: PrefsManager,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onCancel: () -> Unit
    ) {
        val prompt = BiometricPrompt(
            activity,
            ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onSuccess()

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    val userCancelled = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                        errorCode == BiometricPrompt.ERROR_CANCELED
                    if (!userCancelled && prefs.hasPin()) {
                        // Hardware problem or biometric lockout: offer the in-app PIN instead
                        showPinDialog(activity, prefs, onSuccess, onCancel)
                    } else {
                        if (!userCancelled) Toast.makeText(activity, errString, Toast.LENGTH_SHORT).show()
                        onCancel()
                    }
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        prompt.authenticate(info)
    }

    fun showPinDialog(
        activity: FragmentActivity,
        prefs: PrefsManager,
        onSuccess: () -> Unit,
        onCancel: () -> Unit = {}
    ) {
        // Called again after an async PIN check: the screen may be gone by then
        if (!activity.isAlive()) return
        val lockoutMs = prefs.pinLockoutRemainingMs()
        if (lockoutMs > 0) {
            val seconds = ((lockoutMs + 999) / 1000).toInt()
            Toast.makeText(activity, activity.getString(R.string.auth_pin_lockout, seconds), Toast.LENGTH_LONG).show()
            onCancel()
            return
        }
        val input = pinInput(activity, activity.getString(R.string.auth_pin_hint))
        AlertDialog.Builder(activity)
            .setTitle(R.string.auth_pin_title)
            .setView(input)
            .setCancelable(false)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pin = input.text.toString().trim()
                activity.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.Default) { prefs.verifyPin(pin) }
                    if (!activity.isAlive()) return@launch
                    if (ok) {
                        onSuccess()
                    } else {
                        val left = prefs.remainingFreeAttempts()
                        val msg = if (left > 0) activity.getString(R.string.auth_pin_wrong_left, left)
                        else activity.getString(R.string.auth_pin_wrong)
                        Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show()
                        showPinDialog(activity, prefs, onSuccess, onCancel)
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> onCancel() }
            .show()
    }

    /**
     * Sets, changes or removes the in-app PIN. A new PIN must be typed twice (one typo would
     * otherwise lock the user out). Removing is refused when it would leave active locks
     * without any way to authenticate.
     */
    fun showSetPinDialog(activity: FragmentActivity, prefs: PrefsManager, locksInUse: Boolean, onChanged: () -> Unit = {}) {
        if (!activity.isAlive()) return
        val input = pinInput(activity, activity.getString(R.string.auth_pin_set_hint))
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_set_pin)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val pin = input.text.toString().trim()
                when {
                    pin.isEmpty() && locksInUse && !isSystemAuthAvailable(activity) ->
                        Toast.makeText(activity, R.string.auth_pin_remove_refused, Toast.LENGTH_LONG).show()
                    pin.isEmpty() -> {
                        prefs.setPin(null)
                        Toast.makeText(activity, R.string.auth_pin_removed, Toast.LENGTH_SHORT).show()
                        onChanged()
                    }
                    pin.length < 4 ->
                        Toast.makeText(activity, R.string.auth_pin_too_short, Toast.LENGTH_SHORT).show()
                    else -> showConfirmPinDialog(activity, prefs, pin, onChanged)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showConfirmPinDialog(activity: FragmentActivity, prefs: PrefsManager, firstPin: String, onChanged: () -> Unit) {
        if (!activity.isAlive()) return
        val input = pinInput(activity, activity.getString(R.string.auth_pin_hint))
        AlertDialog.Builder(activity)
            .setTitle(R.string.auth_pin_confirm_title)
            .setView(input)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                if (input.text.toString().trim() != firstPin) {
                    Toast.makeText(activity, R.string.auth_pin_mismatch, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                activity.lifecycleScope.launch {
                    withContext(Dispatchers.Default) { prefs.setPin(firstPin) }
                    if (!activity.isAlive()) return@launch
                    Toast.makeText(activity, R.string.auth_pin_saved, Toast.LENGTH_SHORT).show()
                    onChanged()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun FragmentActivity.isAlive(): Boolean = !isFinishing && !isDestroyed

    private fun pinInput(context: Context, hintText: String) = EditText(context).apply {
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        hint = hintText
        val h = ThemeHelper.dp(context, 20)
        val v = ThemeHelper.dp(context, 12)
        setPadding(h, v, h, v)
    }
}
