package com.w3ir.notepad.security

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock

/**
 * Process-wide "session unlocked" state.
 *
 * The session survives rotation and in-app navigation, and expires once the app has
 * been in the background for longer than [GRACE_MS] (long enough for a file picker or
 * share sheet round-trip, short enough that a phone left on a table re-locks).
 */
class AppLock(
    private val graceMsProvider: () -> Long = { GRACE_MS },
    private val onBackgrounded: () -> Unit = {},
    private val clock: () -> Long = { SystemClock.elapsedRealtime() }
) : Application.ActivityLifecycleCallbacks {

    @Volatile
    var isUnlocked: Boolean = false
        private set

    private var startedActivities = 0
    private var backgroundedAt = 0L
    private var inExternalPicker = false
    private var pickerOwnerId = 0

    fun markUnlocked() {
        isUnlocked = true
    }

    fun lockNow() {
        cancelExternalPickerRoundTrip()
        isUnlocked = false
    }

    /**
     * Grants a temporary grace window (at least [GRACE_MS]) for the next external ActivityResult
     * picker launched by [owner] (SAF file picker, voice input), so auto-lock "0 s" does not lock
     * the user out mid-action.
     */
    fun allowExternalPickerRoundTrip(owner: Activity? = null) =
        allowPickerForId(owner?.let(System::identityHashCode) ?: 0)

    internal fun allowPickerForId(ownerId: Int) {
        inExternalPicker = true
        pickerOwnerId = ownerId
    }

    fun cancelExternalPickerRoundTrip() {
        inExternalPicker = false
        pickerOwnerId = 0
    }

    internal fun onStarted(startingOwnerId: Int = 0) {
        if (startedActivities == 0 && backgroundedAt > 0L) {
            val elapsed = clock() - backgroundedAt
            val sameOwner = pickerOwnerId == 0 || startingOwnerId == 0 || pickerOwnerId == startingOwnerId
            val grace = if (inExternalPicker && sameOwner) maxOf(graceMsProvider(), GRACE_MS) else graceMsProvider()
            cancelExternalPickerRoundTrip()
            if (shouldExpire(elapsed, grace)) isUnlocked = false
            backgroundedAt = 0L
        }
        startedActivities++
    }

    internal fun onResumed() {
        // Translucent system sheets (voice input popup) only pause the activity without
        // stopping it: clear the flag on resume so a later real backgrounding still locks & backs up.
        cancelExternalPickerRoundTrip()
    }

    internal fun onStopped(changingConfigurations: Boolean = false) {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0 && !changingConfigurations) {
            backgroundedAt = clock()
            if (!inExternalPicker) onBackgrounded()
        }
    }

    override fun onActivityStarted(activity: Activity) = onStarted(System.identityHashCode(activity))
    override fun onActivityResumed(activity: Activity) = onResumed()
    override fun onActivityStopped(activity: Activity) = onStopped(activity.isChangingConfigurations)

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    companion object {
        const val GRACE_MS = 60_000L

        /** Pure timeout check: 0 ms locks immediately on any background round-trip. */
        fun shouldExpire(elapsedMs: Long, graceMs: Long): Boolean =
            if (graceMs <= 0L) true else elapsedMs > graceMs
    }
}
