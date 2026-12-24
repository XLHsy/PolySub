package icu.nullptr.polyglot.youtube

import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import icu.nullptr.polyglot.captions.CaptionCue
import icu.nullptr.polyglot.util.DexKitSession
import icu.nullptr.polyglot.util.findAndHookAfter
import icu.nullptr.polyglot.util.hookAfter
import icu.nullptr.polyglot.util.logD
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
    private var lastMediaTitle: String = ""
    @Volatile
    private var lastMediaKey: String = ""
    @Volatile
    private var lastMediaVideoId: String = ""
    @Volatile
    private var videoSwitchCount: Int = 0

    internal data class MetadataTransition(
        val newTitle: String,
        val newKey: String,
        val newVideoId: String,
        val isNewVideo: Boolean,
    )

    internal fun evaluateMetadataTransition(
        prevTitle: String,
        prevKey: String,
        prevVideoId: String,
        incomingTitle: String,
        incomingKey: String,
        incomingVideoId: String,
    ): MetadataTransition {
        val hadPrevious = prevTitle.isNotBlank() || prevKey.isNotBlank()
        if (!hadPrevious) {
            return MetadataTransition(
                newTitle = incomingTitle,
                newKey = incomingKey,
                newVideoId = incomingVideoId,
                isNewVideo = false,
            )
        }
        val sameKey = incomingKey.isNotEmpty() && prevKey.isNotEmpty() && incomingKey == prevKey
        val sameTitleFillingKey = prevTitle == incomingTitle && (incomingKey.isEmpty() || prevKey.isEmpty())
        val isSameVideo = sameKey || sameTitleFillingKey
        val resolvedVideoId = when {
            incomingVideoId.isNotBlank() -> incomingVideoId
            isSameVideo -> prevVideoId
            else -> ""
        }
        val resolvedKey = when {
            incomingKey.isNotEmpty() -> incomingKey
            isSameVideo -> prevKey
            else -> ""
        }
        return MetadataTransition(
            newTitle = incomingTitle,
            newKey = resolvedKey,
            newVideoId = resolvedVideoId,
            isNewVideo = !isSameVideo,
        )
    }

    private val YT_VIDEO_ID_EXACT = Regex("^[A-Za-z0-9_-]{11}$")
    private val YT_THUMB_ID_REGEX = Regex("(?:/vi(?:_webp)?/|watch\\?v=|youtu\\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})")

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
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

    private val loopListeners = java.util.concurrent.CopyOnWriteArrayList<(CaptionCue?) -> Boolean>()

    override fun install(dexkit: DexKitSession): Int {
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

            val resolvedVideoId = extractYouTubeVideoId(id)
                .ifBlank { extractYouTubeVideoId(meta.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)) }
                .ifBlank { extractYouTubeVideoId(meta.getString(MediaMetadata.METADATA_KEY_ART_URI)) }
                .ifBlank { extractYouTubeVideoId(meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)) }
                .ifBlank { extractYouTubeVideoId(meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)) }

            // Ignore duration/artwork updates for the same video (including titles containing '|')!
            val transition = evaluateMetadataTransition(
                prevTitle = lastMediaTitle,
                prevKey = lastMediaKey,
                prevVideoId = lastMediaVideoId,
                incomingTitle = title,
                incomingKey = resolvedVideoId.ifBlank { id },
                incomingVideoId = resolvedVideoId,
            )
            if (transition.isNewVideo) {
                videoSwitchCount++
                setLoopCue(null)
                CaptionHook.onHostVideoChanged("media_metadata")
            }
            lastMediaTitle = transition.newTitle
            lastMediaKey = transition.newKey
            lastMediaVideoId = transition.newVideoId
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

    fun currentVideoTitle(): String = lastMediaTitle

    fun currentVideoId(): String = lastMediaVideoId

    fun isInitialVideo(): Boolean = videoSwitchCount == 0

    fun extractYouTubeVideoId(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (YT_VIDEO_ID_EXACT.matches(trimmed)) return trimmed
        YT_THUMB_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
        return ""
    }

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

    fun addLoopListener(listener: (CaptionCue?) -> Boolean) {
        loopListeners.add(listener)
    }

    private fun notifyLoopStateChanged() {
        val target = loopTarget
        mainHandler.post {
            val dead = ArrayList<(CaptionCue?) -> Boolean>()
            for (l in loopListeners) {
                val keep = runCatching { l(target) }.getOrDefault(false)
                if (!keep) dead += l
            }
            if (dead.isNotEmpty()) {
                loopListeners.removeAll(dead.toSet())
            }
        }
    }
}
