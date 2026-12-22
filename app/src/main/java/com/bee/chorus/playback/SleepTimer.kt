package com.bee.chorus.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Player
import com.bee.chorus.data.Settings
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Sleep timer: pause playback after N minutes, or when the current track ends.
 *
 * Runs on the main thread (start/cancel come from UI taps and the player callbacks already
 * arrive on the main looper) and survives process death: [restore] — called by
 * PlaybackService.onCreate — re-arms whatever [Settings] holds. A countdown is stored as a
 * wall-clock epoch-ms deadline; an end-of-track timer as a flag. If the deadline passed
 * while the process was dead (or is under ~5 s away), [restore] just pauses and clears it
 * rather than arming a timer that would fire immediately.
 *
 * While armed it owns at most two Handler callbacks, and only ever one *periodic* one:
 *  - timed modes: a single [expire] runnable posted for the exact remaining time, plus a
 *    1 Hz [tick] refresh **only while a listener is registered** (i.e. while a screen is
 *    actually showing the countdown). Headless — screen closed, audio playing in the
 *    background — the timer costs the main looper zero wakeups per second instead of the
 *    ~3,600 a 60-minute countdown used to burn.
 *  - [Mode.END_OF_TRACK]: one exactly-delayed "fire at track end" runnable, re-armed from
 *    every player event, so seeks, pauses and track changes stay correct.
 * When it fires it pauses through the shared [PlayerHolder] controller, so it works from
 * any screen or with none open.
 *
 * Persistence is best-effort by design: it is dropped when [restore] has never been called
 * (no app context), and a dead process cannot fire a timer — the next start pauses instead.
 *
 * Listeners are held strongly — [PlayerPanel] adds one in `show()` and removes it in
 * `hide()`. Anyone registering outside that pattern must remove in the Activity's onDestroy.
 */
object SleepTimer {

    enum class Mode { OFF, COUNTDOWN, END_OF_TRACK }

    /** How close to the scheduled fire time a track change is treated as "it just ended". */
    private const val FIRE_TOLERANCE_MS = 1_500L

    /** A deadline this close (or already past) is honoured immediately on restore. */
    private const val MIN_RESTORE_MS = 5_000L

    private val main = Handler(Looper.getMainLooper())

    /** Visible countdown refresh period. Only runs while a listener is registered. */
    private const val COUNTDOWN_TICK_MS = 1_000L

    /** Held strongly; every current registration is paired with a view lifecycle. */
    private val listeners = CopyOnWriteArrayList<(SleepTimer) -> Unit>()

    /** App context for the persisted timer; null until [restore] is called. */
    private var appCtx: Context? = null

    @Volatile private var mode = Mode.OFF

    /** Countdown target on the elapsed-realtime clock (immune to wall-clock changes). */
    private var endTimeMs = 0L

    /** True while a 1 Hz countdown refresh is in flight, so chains cannot stack up. */
    private var tickScheduled = false

    // ---- end-of-track bookkeeping ----

    /** mediaId the timer is waiting on; null when no fire is scheduled. */
    private var armedMediaId: String? = null

    /** uptimeMillis at which [fire] is due (only meaningful while armed). */
    private var nextFireAt = 0L

    // ---------------------------------------------------------------- public

    /**
     * Re-arm the timer persisted in [Settings]. Called once per process by
     * PlaybackService.onCreate.
     *
     * No-op when a timer is already armed in memory (the prefs hold the same state), so a
     * service that is destroyed and recreated cannot stack a second countdown. Playback is
     * never started by this: the restored queue is paused, so an expired deadline is
     * already satisfied when the player is idle.
     */
    fun restore(context: Context) {
        appCtx = context.applicationContext
        if (mode != Mode.OFF) return

        val deadline = Settings.sleepDeadline(context)
        if (deadline > 0L) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= MIN_RESTORE_MS) {
                // Expired (or about to) while the process was dead: honour it now and
                // forget it, rather than pausing a track the user has just restarted.
                PlayerHolder.whenReady { it.pause() }
                clearPersisted()
                return
            }
            mode = Mode.COUNTDOWN
            endTimeMs = SystemClock.elapsedRealtime() + remaining
            main.postDelayed(expire, remaining)
            scheduleFade()
            if (listeners.isNotEmpty()) ensureTick()
            notifyListeners()
            return
        }
        if (Settings.sleepEndOfTrack(context)) {
            mode = Mode.END_OF_TRACK
            PlayerHolder.addPlayerListener(playerListener)
            rearmEndOfTrack()
            notifyListeners()
        }
    }

    /** Pause playback in [minutes] minutes, replacing any current timer. */
    fun startCountdown(minutes: Int) {
        disarm()
        mode = Mode.COUNTDOWN
        endTimeMs = SystemClock.elapsedRealtime() + minutes * 60_000L
        // The one callback that matters, watched or not: pause exactly at zero.
        main.postDelayed(expire, remainingMs())
        scheduleFade()
        // The 1 Hz refresh only exists to redraw a visible countdown.
        if (listeners.isNotEmpty()) ensureTick()
        // Wall-clock, so the deadline still means something after process death.
        persist(System.currentTimeMillis() + remainingMs(), endOfTrack = false)
    }

    /** Let the current track finish, then pause. Replaces any current timer. */
    fun startEndOfTrack() {
        disarm()
        mode = Mode.END_OF_TRACK
        PlayerHolder.addPlayerListener(playerListener)
        rearmEndOfTrack()
        notifyListeners()
        persist(0L, endOfTrack = true)
    }

    /** Stop the timer without touching playback. No-op when nothing is running. */
    fun cancel() {
        if (mode == Mode.OFF) return
        disarm()
        mode = Mode.OFF
        clearPersisted()
        notifyListeners()
    }

    fun mode(): Mode = mode

    /** Milliseconds left on a countdown; 0 in every other mode. */
    fun remainingMs(): Long = when (mode) {
        Mode.COUNTDOWN -> (endTimeMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        else -> 0L
    }

    /** Register for state/tick changes. Adding the same instance twice is a no-op. */
    fun addListener(l: (SleepTimer) -> Unit) {
        listeners.addIfAbsent(l)
        // A countdown armed before this screen existed has no periodic refresh running;
        // start one now, or the label would sit frozen until the next mode change.
        if (mode == Mode.COUNTDOWN) ensureTick()
    }

    /** Unregister [l]. Safe to call when it was never added. */
    fun removeListener(l: (SleepTimer) -> Unit) {
        listeners.remove(l)
    }

    // ---------------------------------------------------------------- internals

    /** Drop every pending callback and (if end-of-track) the player listener. */
    private fun disarm() {
        main.removeCallbacks(tick)
        main.removeCallbacks(expire)
        main.removeCallbacks(fire)
        main.removeCallbacks(fadeStarter)
        main.removeCallbacks(fadeRamp)
        tickScheduled = false
        stopFade()
        if (mode == Mode.END_OF_TRACK) PlayerHolder.removePlayerListener(playerListener)
        armedMediaId = null
        nextFireAt = 0L
    }

    private fun notifyListeners() {
        for (l in listeners) l(this)
    }

    /**
     * Mirror the armed timer into [Settings] (best-effort: no context yet, no write).
     * `deadlineMs` is wall-clock, 0 for the end-of-track mode and for "off".
     */
    private fun persist(deadlineMs: Long, endOfTrack: Boolean) {
        val ctx = appCtx ?: return
        Settings.setSleepTimer(ctx, deadlineMs, endOfTrack)
    }

    private fun clearPersisted() = persist(0L, endOfTrack = false)

    // ---- countdown ----

    /**
     * One UI refresh per second, and only while something is watching. If no listener is
     * registered the countdown keeps no periodic callback at all — [expire] is already
     * posted for the exact end, so a headless 60-minute timer wakes the looper once, not
     * 3,600 times. Firing is [expire]'s job, not this runnable's, so the two can overlap
     * harmlessly: whichever lands first pauses, and the other sees mode != COUNTDOWN.
     */
    private val tick = object : Runnable {
        override fun run() {
            tickScheduled = false
            if (mode != Mode.COUNTDOWN) return
            if (remainingMs() <= 0L) {
                expireCountdown()
                return
            }
            notifyListeners()   // one UI update per second, nothing between
            if (listeners.isNotEmpty()) {
                tickScheduled = true
                main.postDelayed(this, COUNTDOWN_TICK_MS)
            }
        }
    }

    /** Start the 1 Hz refresh if one is not already running (avoids stacking chains). */
    private fun ensureTick() {
        if (mode != Mode.COUNTDOWN || tickScheduled) return
        tickScheduled = true
        main.post(tick)
    }

    /** The countdown's single wakeup when headless: pause playback at zero. */
    // Explicit Runnable type: the lambda refers to itself (to re-post), which Kotlin's
    // type checker cannot infer.
    private val expire: Runnable = Runnable {
        if (mode != Mode.COUNTDOWN) return@Runnable
        val left = remainingMs()
        if (left > 0L) {
            // Woke early (only a stale post can do that): top the countdown up rather
            // than pausing before the timer asked for it.
            main.removeCallbacks(expire)
            main.postDelayed(expire, left)
            return@Runnable
        }
        expireCountdown()
    }

    /**
     * Zero on a countdown: pause and clear the timer. A paused or empty player makes the
     * pause a no-op, which is still the right outcome.
     */
    private fun expireCountdown() {
        PlayerHolder.whenReady { it.pause() }
        disarm()
        mode = Mode.OFF
        clearPersisted()
        notifyListeners()
    }

    // ---- sleep fade-out ----

    /**
     * A countdown ends by gliding the volume down over its last seconds instead of
     * cutting the music mid-note. Skipped entirely while a crossfade owns the player's
     * volume ([Crossfade.anyFading]) — the deadline still pauses exactly on time, just
     * without the glide — and aborted on any track change or seek-out, which fall back
     * to the plain deadline pause. The fade is garnish; [expire] is the guarantee.
     */
    private const val FADE_MS = 10_000L
    private const val FADE_STEP_MS = 250L
    private var sleepFading = false

    /** The item the glide started on; a different current item aborts it. */
    private var fadeMediaId: String? = null

    /** Post the glide's start for [FADE_MS] before the deadline. */
    private fun scheduleFade() {
        if (mode != Mode.COUNTDOWN) return
        val left = remainingMs()
        if (left <= FADE_MS) maybeStartFade()
        else main.postDelayed(fadeStarter, left - FADE_MS)
    }

    private val fadeStarter = Runnable { maybeStartFade() }

    private fun maybeStartFade() {
        if (mode != Mode.COUNTDOWN) return
        if (remainingMs() <= 0L) return          // expire is already due
        if (Crossfade.anyFading) return          // a crossfade owns the volume; pause hard
        val p = PlayerHolder.player ?: return
        if (!p.isPlaying) return
        sleepFading = true
        fadeMediaId = p.currentMediaItem?.mediaId
        main.postDelayed(fadeRamp, FADE_STEP_MS)
    }

    // Explicit Runnable type: the lambda re-posts itself, which Kotlin cannot infer.
    private val fadeRamp = object : Runnable {
        override fun run() {
            if (!sleepFading) return
            if (mode != Mode.COUNTDOWN) { stopFade(); return }
            // A crossfade armed mid-glide: it owns the volume now, so yield without
            // touching it — stopFade's volume restore would pop the ramp back to full.
            // The deadline still pauses via expireCountdown; crossfade.cancel then
            // restores the volume on the resulting pause.
            if (Crossfade.anyFading) { sleepFading = false; fadeMediaId = null; return }
            val p = PlayerHolder.player ?: run { stopFade(); return }
            if (p.currentMediaItem?.mediaId != fadeMediaId) { stopFade(); return }
            val left = remainingMs()
            if (left > FADE_MS) {
                // The deadline moved out from under us (a seek backwards): give up the
                // glide and book a new start for the new deadline.
                stopFade()
                main.postDelayed(fadeStarter, (left - FADE_MS).coerceAtLeast(FADE_STEP_MS))
                return
            }
            p.volume = (left.toFloat() / FADE_MS).coerceIn(0f, 1f)
            if (left <= 0L) {
                expireCountdown()   // pause first, so full volume is never heard again
                p.volume = 1f
                return
            }
            main.postDelayed(this, FADE_STEP_MS)
        }
    }

    /** Abort the glide and put the player's volume back where others expect it. */
    private fun stopFade() {
        sleepFading = false
        fadeMediaId = null
        PlayerHolder.player?.takeIf { it.volume < 1f }?.volume = 1f
    }

    // ---- end of track ----

    private val fire = Runnable {
        if (mode != Mode.END_OF_TRACK) return@Runnable
        val p = PlayerHolder.player
        if (p == null) return@Runnable              // not bound; a later event re-arms
        if (!p.isPlaying) {
            // Paused before the track could finish (or playback ended at the queue's
            // end, which needs no timer): do not consume. A later player event
            // re-arms; a finished queue clears the timer outright.
            if (p.playbackState == Player.STATE_ENDED) {
                disarm()
                mode = Mode.OFF
                clearPersisted()
                notifyListeners()
            }
            return@Runnable
        }
        onEndOfTrack()
    }

    /**
     * Fires from every player event while end-of-track is armed: one delayed runnable
     * sits exactly [duration - position] away, so seeks, pauses, resumes and skips all
     * re-target it. A track change is either the armed track just having ended (the
     * event beat the already-due runnable — stop now, the next track is milliseconds
     * in) or a user skip (re-target the new track); the scheduled due-time tells them
     * apart.
     */
    private val playerListener: (Player) -> Unit = { p ->
        if (mode == Mode.END_OF_TRACK) {
            val current = p.currentMediaItem?.mediaId
            if (armedMediaId != null && current != armedMediaId) {
                if (SystemClock.uptimeMillis() >= nextFireAt - FIRE_TOLERANCE_MS) {
                    onEndOfTrack()
                } else {
                    rearmEndOfTrack()
                }
            } else {
                rearmEndOfTrack()
            }
        }
    }

    private fun rearmEndOfTrack() {
        main.removeCallbacks(fire)
        armedMediaId = null
        nextFireAt = 0L
        if (mode != Mode.END_OF_TRACK) return
        val p = PlayerHolder.player ?: return
        if (!p.isPlaying) {
            // Paused/idle: nothing is counting down. The next player event re-arms;
            // a queue that has fully ended has nothing left to wait for.
            if (p.playbackState == Player.STATE_ENDED) {
                disarm()
                mode = Mode.OFF
                clearPersisted()
                notifyListeners()
            }
            return
        }
        val duration = p.duration
        if (duration == C.TIME_UNSET || duration <= 0) return   // unknown yet; next event retries
        armedMediaId = p.currentMediaItem?.mediaId
        val remaining = (duration - p.currentPosition).coerceAtLeast(0L)
        nextFireAt = SystemClock.uptimeMillis() + remaining
        main.postDelayed(fire, remaining)
    }

    private fun onEndOfTrack() {
        PlayerHolder.whenReady { it.pause() }
        disarm()
        mode = Mode.OFF
        clearPersisted()
        notifyListeners()
    }
}
