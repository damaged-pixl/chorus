package com.bee.chorus.playback

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.bee.chorus.data.Settings
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory

/**
 * Dual-player crossfade that never swaps the session player.
 *
 * Design, and why: Media3's [MediaSession] is built on exactly one [Player], and
 * every consumer — the notification, the widget, the sleep timer, queue persistence —
 * reads that one object. A classic two-player crossfade swaps players mid-track, which
 * breaks all of those unless the session is rebuilt on a delegating player. This
 * instead keeps the session player as the *only* session player:
 *
 *  1. When the main player enters the last `fade` seconds of a track, a *shadow*
 *     [ExoPlayer] is created on the same audio session id (so the equaliser keeps
 *     shaping both), with its own [ReplayGainProvider] (so the incoming track carries
 *     its own gain rather than the outgoing one's).
 *  2. Over the fade window the main player's volume ramps down while the shadow ramps
 *     in, playing the next queue item.
 *  3. At the moment the main player would naturally auto-advance, the shadow is at
 *     (or within a few ms of) the same content position. The takeover seeks the main
 *     player to that position in the now-current item, restores its volume, and
 *     releases the shadow. The seek lands on audio the shadow was already producing,
 *     so the handover is masked by the fade itself.
 *
 * Cancel rules (all restore the main volume to 1): pause, skip, seek, queue-shape
 * change, idle. The shadow never requests audio focus and never becomes the session
 * player, so nothing outside this class can see it.
 *
 * ReplayGain compromise, stated plainly: during the fade the *outgoing* tail plays
 * through the main player's gain while the *incoming* head plays through the shadow's
 * own gain — both correct for their own track. Only if a change of ReplayGain mode
 * lands inside a fade window would one side carry a stale factor until the transition.
 */
class Crossfade(
    private val context: Context,
    private val audioSessionId: Int,
    private val replayGainMode: () -> Settings.ReplayGainMode,
) {

    private val handler = Handler(Looper.getMainLooper())
    private val gainIo = Executors.newSingleThreadExecutor(DaemonThreadFactory)

    private var fading = false
    private var shadow: ExoPlayer? = null
    private var shadowGain: ReplayGainProvider? = null
    private var hostVolume = 1f
    private var elapsedMs = 0L
    private var fadeMs = 0L
    private var tick: Runnable? = null
    private var host: Player? = null

    /** True while a fade window is open. The service checks this on every transition. */
    val isFading: Boolean get() = fading

    /**
     * A 500 ms arm-check ticker. Player events fire only at discrete moments — play,
     * pause, seek, transition — and a track plays for minutes without any of them, so
     * the fade-point test has to run on a clock, exactly like the UI's seek-bar tick.
     * The guard inside [maybeArm] makes every tick a no-op while nothing is near its
     * end; the ticker runs only while the host is playing.
     */
    private val armTicker = object : Runnable {
        override fun run() {
            host?.let { maybeArm(it) }
            if (host != null) handler.postDelayed(this, 500L)
        }
    }

    /** The host started (or resumed) playing: the ticker follows it. */
    fun onHostPlaying(player: Player) {
        host = player
        handler.removeCallbacks(armTicker)
        handler.postDelayed(armTicker, 500L)
        // A resume can land straight inside a fade window; one arm-check now, and the
        // ticker keeps testing from here.
        maybeArm(player)
    }

    /** The host paused: any open fade is cancelled and the ticker stops. */
    fun onHostPaused(player: Player) {
        handler.removeCallbacks(armTicker)
        cancel(player)
    }

    /**
     * Called from the service's `onEvents` hook. Arms the fade when the host player
     * has entered the last `fade` seconds of a track that has a next item to fade
     * into. Cheap to call often: every guard is a field or a seek-free read.
     */
    fun maybeArm(player: Player) {
        if (fading) return
        val seconds = Settings.crossfadeSeconds(context)
        if (seconds <= 0) return
        // End-of-track sleep must stop at the boundary it was promised, not glide
        // past it into a fade.
        if (SleepTimer.mode() == SleepTimer.Mode.END_OF_TRACK) return
        if (!player.isPlaying || player.playbackState != Player.STATE_READY) return
        if (player.repeatMode == Player.REPEAT_MODE_ONE) return
        val duration = player.duration
        if (duration == C.TIME_UNSET || duration <= 0L) return
        val fade = seconds * 1000L
        if (duration <= fade * 2L) return
        val armPos = player.currentPosition
        if (armPos < duration - fade) return
        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET) return
        val next: MediaItem = player.getMediaItemAt(nextIndex)
        if (next.mediaId == player.currentMediaItem?.mediaId) return
        val uri = next.localConfiguration?.uri ?: return

        val host = player
        val ownGain = ReplayGainProvider()
        val sp = ExoPlayer.Builder(context, ChorusRenderersFactory(context, ownGain))
            .setAudioAttributes(
                androidx.media3.common.AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                /* handleAudioFocus = */ false   // the session player owns focus
            )
            .build()
        sp.setAudioSessionId(audioSessionId)
        sp.volume = 0f
        sp.playbackParameters = PlaybackParameters(host.playbackParameters.speed)
        sp.setMediaItem(next)
        sp.prepare()
        sp.play()
        // A shadow that dies mid-window must not leave the incoming silent while the
        // outgoing keeps fading to nothing: restore the host and stand down.
        // STATE_ENDED is legitimate mid-window (next track shorter than the fade).
        sp.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) { cancel(host) }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_IDLE) cancel(host)
            }
        })
        // The incoming track's gain is parsed off the playback looper, same as the
        // service does at a transition.
        val id = next.mediaId.toLongOrNull()
        val mode = replayGainMode()
        if (id != null) {
            gainIo.execute { ownGain.setFactor(ReplayGain.factorFor(context, id, uri, mode)) }
        }

        shadow = sp
        shadowGain = ownGain
        fading = true
        anyFading = true
        // The ramp's length is the time actually left, not the configured fade: the
        // arm ticker can wake up to half a second after the fade point, and a ramp
        // sized for the full window would then be truncated at the natural
        // transition — outgoing track chopped mid-fade, incoming jumped from mid
        // volume to full. Starting from the real remaining time is what lands the
        // handover exactly on the boundary whatever the arm latency.
        fadeMs = (duration - armPos).coerceAtLeast(1L)
        elapsedMs = 0L

        // Volume ramp, driven by the host's own playback clock: every tick re-reads
        // the position, so the ramp always lands exactly on the natural transition
        // however late the arm was (the old step-count ramp assumed it had started
        // at the fade point and was truncated when it hadn't). Equal-power (cos/sin),
        // not linear: perceived loudness follows the sum of powers, and a linear
        // ramp dips to −3 dB mid-fade — audible as "quiet, then the next song gets
        // louder". cos²+sin² = 1 keeps the level flat, so the takeover's volume=1
        // is not a jump.
        val stepMs = (fadeMs / 24).coerceAtLeast(10L)
        val loop = object : Runnable {
            override fun run() {
                if (!fading) return
                elapsedMs = (host.currentPosition - armPos).coerceIn(0L, fadeMs)
                val t = elapsedMs.toFloat() / fadeMs
                val angle = t * (Math.PI.toFloat() / 2f)
                hostVolume = kotlin.math.cos(angle)
                host.volume = hostVolume
                shadow?.volume = kotlin.math.sin(angle)
                if (elapsedMs < fadeMs) handler.postDelayed(this, stepMs)
            }
        }
        tick = loop
        handler.postDelayed(loop, stepMs)
    }

    /**
     * The main player just transitioned while a fade was open. [elapsedMs] is how much
     * of the incoming track the shadow has already produced, so the host seeks there
     * and carries on: nothing outside this class ever learns a crossfade happened.
     */
    fun completeTakeover(player: Player) {
        if (!fading) return
        stopRamp()
        val pos = elapsedMs
        player.volume = 1f
        hostVolume = 1f
        if (pos in 1 until (player.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE)) {
            player.seekTo(pos)
        }
        releaseShadow()
    }

    /**
     * Any exit that is not the natural transition — pause, skip, seek, queue-shape
     * change, idle. Restores the host volume and drops the shadow; the next arm
     * starts fresh from wherever playback actually is.
     */
    fun cancel(player: Player?) {
        if (!fading) return
        stopRamp()
        player?.volume = 1f
        hostVolume = 1f
        releaseShadow()
    }

    private fun stopRamp() {
        tick?.let { handler.removeCallbacks(it) }
        tick = null
        fading = false
        anyFading = false
    }

    private fun releaseShadow() {
        shadow?.release()
        shadow = null
        shadowGain = null
    }

    /** Service teardown: everything the fade owns dies with it (no persistence). */
    fun release() {
        stopRamp()
        handler.removeCallbacks(armTicker)
        host = null
        releaseShadow()
        gainIo.shutdownNow()
    }

    companion object {
        /**
         * True while any fade window is open. The sleep timer's volume glide reads this
         * so the two ramps never fight over the same player volume; a process has one
         * service and so one Crossfade, but the flag lives on the class because the
         * reader ([SleepTimer]) has no path to the instance.
         */
        @Volatile
        var anyFading = false
            private set
    }

    private object DaemonThreadFactory : ThreadFactory {
        override fun newThread(r: Runnable): Thread =
            Thread(r, "chorus-fade-gain").apply { isDaemon = true }
    }
}
