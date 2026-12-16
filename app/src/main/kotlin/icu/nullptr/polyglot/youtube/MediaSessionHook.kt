package icu.nullptr.polyglot.youtube

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.util.findAndHookAfter
import icu.nullptr.polyglot.util.hookAfter
import icu.nullptr.polyglot.util.logD
import org.luckypray.dexkit.DexKitBridge
import java.lang.ref.WeakReference

object MediaSessionHook : BaseHook {
    override val name = "MediaSessionHook"
    override val totalHooks = 1

    @Volatile
    private var activeSessionRef: WeakReference<MediaSession>? = null
    @Volatile
    private var latestState: PlaybackState? = null
    @Volatile
    private var loopTarget: CaptionCue? = null
    @Volatile
    private var lastMediaIdentity: String = ""

    private val mainHandler = Handler(Looper.getMainLooper())
    private val loopTicker = object : Runnable {
        override fun run() {
            val target = loopTarget ?: return
            if (isPlaying()) {
                val pos = currentPositionMs()
                if (pos >= 0L) {
                    if (pos < target.startMs - 2_500L || pos > target.endMs + 3_500L) {
                        // User manually scrubbed far away; auto-cancel loop
                        loopTarget = null
                        notifyLoopStateChanged()
                        return
                    }
                    if (pos >= target.endMs - 60L) {
                        seekTo(target.startMs, autoPlay = true)
                    }
                }
            }
            mainHandler.postDelayed(this, 120L)
        }
    }

    private val loopListeners = java.util.concurrent.CopyOnWriteArrayList<(CaptionCue?) -> Unit>()

    override fun install(dexkit: DexKitBridge): Int {
        for (ctor in MediaSession::class.java.declaredConstructors) {
            ctor.isAccessible = true
            hookAfter(ctor) { chain, _ ->
                (chain.thisObject as? MediaSession)?.let { rememberSession(it) }
            }
        }

        findAndHookAfter(
            clazz = MediaSession::class.java,
            methodName = "setPlaybackState",
            PlaybackState::class.java,
        ) { chain, _ ->
            val session = chain.thisObject as? MediaSession ?: return@findAndHookAfter
            val state = chain.getArg(0) as? PlaybackState
            rememberSession(session)
            if (state != null) {
                latestState = state
            }
        }

        findAndHookAfter(
            clazz = MediaSession::class.java,
            methodName = "setMetadata",
            MediaMetadata::class.java,
        ) { chain, _ ->
            val session = chain.thisObject as? MediaSession ?: return@findAndHookAfter
            rememberSession(session)
            val meta = chain.getArg(0) as? MediaMetadata ?: return@findAndHookAfter
            val id = meta.getString(MediaMetadata.METADATA_KEY_MEDIA_ID).orEmpty().trim()
            val title = meta.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty().trim()
            if (title.isBlank()) return@findAndHookAfter

            // Ignore duration/artwork updates for the same video! YouTube frequently fires setMetadata
            // first with duration=0 and a second later with the resolved duration, which previously
            // triggered a false video-change reset and wiped the freshly loaded subtitle timeline.
            val identity = if (id.isNotEmpty()) "$id|$title" else title
            if (identity != lastMediaIdentity) {
                val prevTitle = lastMediaIdentity.substringAfter('|', lastMediaIdentity)
                val isSameTitleFillingId = prevTitle == title && (id.isEmpty() || !lastMediaIdentity.contains('|'))
                val hadPrevious = lastMediaIdentity.isNotBlank()
                lastMediaIdentity = identity
                if (hadPrevious && !isSameTitleFillingId) {
                    setLoopCue(null)
                    CaptionHook.onHostVideoChanged("media_metadata")
                }
            }
        }

        logD(name, "Hooked MediaSession playback state & transport controls")
        return 1
    }

    private fun rememberSession(session: MediaSession) {
        activeSessionRef = WeakReference(session)
    }

    private fun controllerOrNull() =
        runCatching { activeSessionRef?.get()?.controller }.getOrNull()

    fun isAvailable(): Boolean = controllerOrNull() != null

    fun isPlaying(): Boolean {
        val state = runCatching { controllerOrNull()?.playbackState }.getOrNull() ?: latestState ?: return false
        return state.state == PlaybackState.STATE_PLAYING || state.state == PlaybackState.STATE_BUFFERING
    }

    fun currentPositionMs(): Long {
        val state = runCatching { controllerOrNull()?.playbackState }.getOrNull() ?: latestState ?: return -1L
        val basePos = state.position
        if (basePos < 0L) return -1L
        if (state.state != PlaybackState.STATE_PLAYING) return basePos
        val updateTime = state.lastPositionUpdateTime
        if (updateTime <= 0L) return basePos
        val elapsed = (SystemClock.elapsedRealtime() - updateTime).coerceAtLeast(0L)
        val speed = if (state.playbackSpeed > 0f) state.playbackSpeed else 1.0f
        return basePos + (elapsed * speed).toLong()
    }

    fun pause(): Boolean =
        runCatching {
            val controller = controllerOrNull() ?: return false
            controller.transportControls.pause()
            true
        }.getOrDefault(false)

    fun play(): Boolean =
        runCatching {
            val controller = controllerOrNull() ?: return false
            controller.transportControls.play()
            true
        }.getOrDefault(false)

    fun seekTo(positionMs: Long, autoPlay: Boolean = true): Boolean =
        runCatching {
            val controller = controllerOrNull() ?: return false
            val target = positionMs.coerceAtLeast(0L)
            controller.transportControls.seekTo(target)
            if (autoPlay && !isPlaying()) {
                controller.transportControls.play()
            }
            true
        }.getOrDefault(false)

    fun currentLoopCue(): CaptionCue? = loopTarget

    fun setLoopCue(cue: CaptionCue?) {
        loopTarget = cue
        mainHandler.removeCallbacks(loopTicker)
        if (cue != null) {
            seekTo(cue.startMs, autoPlay = true)
            mainHandler.postDelayed(loopTicker, 120L)
        }
        notifyLoopStateChanged()
    }

    fun toggleLoopCurrentCue(): CaptionCue? {
        if (loopTarget != null) {
            setLoopCue(null)
            return null
        }
        val cues = CaptionHook.timelineCues()
        if (cues.isEmpty()) return null
        val idx = CaptionHook.currentCueIndex(cues)
        val cue = cues.getOrNull(idx) ?: return null
        setLoopCue(cue)
        return cue
    }

    fun jumpRelativeCue(delta: Int): CaptionCue? {
        val cues = CaptionHook.timelineCues()
        if (cues.isEmpty()) return null
        val curIdx = CaptionHook.currentCueIndex(cues)
        val targetIdx = (curIdx + delta).coerceIn(0, cues.lastIndex)
        val targetCue = cues[targetIdx]
        if (loopTarget != null) {
            setLoopCue(targetCue)
        } else {
            seekTo(targetCue.startMs, autoPlay = true)
        }
        return targetCue
    }

    fun addLoopListener(listener: (CaptionCue?) -> Unit) {
        loopListeners.add(listener)
    }

    private fun notifyLoopStateChanged() {
        val target = loopTarget
        mainHandler.post {
            for (l in loopListeners) {
                runCatching { l(target) }
            }
        }
    }
}
