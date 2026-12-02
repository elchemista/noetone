package io.noetone.radio.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.noetone.radio.MainActivity
import io.noetone.radio.RadioApplication
import io.noetone.radio.R
import io.noetone.radio.runtimeString
import io.noetone.radio.data.Episode
import io.noetone.radio.data.JobState
import io.noetone.radio.data.Segment
import io.noetone.radio.speech.KokoroSpeechEngine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal const val PLAY_EPISODE = "play_episode"
internal const val PLAY_RADIO = "play_radio"
internal const val SET_TIMER = "set_timer"
internal const val SET_NIGHT = "set_night"
internal const val SKIP_RADIO = "skip_radio"
internal const val STOP_CHAPTER = "stop_chapter"
internal const val CHAPTER_ID = "chapter_id"
internal const val NIGHT = "night"
internal const val EPISODE_ID = "episode_id"
internal const val SEGMENT_ID = "segment_id"
internal const val MINUTES = "minutes"

data class PlaybackState(
    val episodeId: String? = null,
    val segmentId: String? = null,
    val playing: Boolean = false,
    val radio: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val timerMinutes: Int? = null,
    val error: String? = null,
    val night: Boolean = false,
    val voice: String? = null,
    val label: String? = null,
)

@UnstableApi
class PlaybackService : MediaSessionService(), Player.Listener {
    private val app get() = application as RadioApplication
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var player: ExoPlayer
    private lateinit var session: MediaSession
    private var episodes = emptyList<Episode>()
    private var playingEpisodeId: String? = null
    private var radioMode = false
    private var advancingRadio = false
    private val director = RadioDirector()
    private var hostSegmentId: String? = null
    private var playlist = emptyList<Segment>()
    private var timer: Job? = null
    private var timerMinutes: Int? = null
    private var night = false
    private var normalSpeed = 1f
    private var lastSave: Long = 0
    private var error: String? = null
    private var playRequest: Job? = null

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this).build().apply {
            setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
            setHandleAudioBecomingNoisy(true)
            setWakeMode(C.WAKE_MODE_LOCAL)
            addListener(this@PlaybackService)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(open).setCallback(SessionCallbacks()).build()
        scope.launch {
            app.repository.episodes.collect { updates ->
                episodes = updates
                appendReadySegments()
            }
        }
        scope.launch {
            while (true) {
                refreshState()
                val now = SystemClock.elapsedRealtime()
                if (player.isPlaying && now - lastSave >= 2_000) {
                    lastSave = now
                    savePosition()
                }
                delay(250)
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    private inner class SessionCallbacks : MediaSession.Callback {
        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            if (controller.packageName != packageName || controller.uid != applicationInfo.uid) return result
            val commands = result.availableSessionCommands.buildUpon()
            for (action in listOf(PLAY_EPISODE, PLAY_RADIO, SET_TIMER, SET_NIGHT, SKIP_RADIO, STOP_CHAPTER)) {
                commands.add(SessionCommand(action, Bundle.EMPTY))
            }
            return MediaSession.ConnectionResult.accept(commands.build(), result.availablePlayerCommands)
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            command: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (controller.packageName != packageName || controller.uid != applicationInfo.uid) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
            }
            when (command.customAction) {
                PLAY_EPISODE -> {
                    val id = args.getString(EPISODE_ID)
                    requestPlayback {
                        val episode = episodes.firstOrNull { it.id == id }
                            ?: app.repository.episodes.first().firstOrNull { it.id == id }
                        if (episode != null) playEpisode(episode, args.getString(SEGMENT_ID), false)
                        else reportError(runtimeString(R.string.playback_episode_unavailable))
                    }
                }
                PLAY_RADIO -> requestPlayback {
                    director.restart()
                    playNextRadio(explicit = true)
                }
                SKIP_RADIO -> if (radioMode) requestPlayback { playNextRadio(explicit = true) }
                STOP_CHAPTER -> stopChapter(args.getString(CHAPTER_ID))
                SET_TIMER -> setTimer(args.getInt(MINUTES).takeIf { it in setOf(15, 30, 60, 120) })
                SET_NIGHT -> setNight(args.getBoolean(NIGHT))
                else -> return super.onCustomCommand(session, controller, command, args)
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun stopChapter(chapterId: String?) {
        playRequest?.cancel()
        if (playlist.none { it.chapterId == chapterId }) return
        playingEpisodeId = null
        radioMode = false
        hostSegmentId = null
        playlist = emptyList()
        player.pause()
        player.stop()
        player.clearMediaItems()
        setTimer(null)
    }

    private fun requestPlayback(request: suspend () -> Unit) {
        playRequest?.cancel()
        playRequest = scope.launch { request() }
    }

    private suspend fun playNextRadio(explicit: Boolean = false) {
        val library = episodes.ifEmpty { app.repository.episodes.first() }
        val pick = director.next(library, night)
        if (pick == null) {
            if (explicit && !radioMode) reportError(runtimeString(R.string.playback_radio_requires_chapter))
            if (radioMode) {
                player.pause()
                if (explicit) reportError(runtimeString(R.string.playback_radio_end))
            }
            return
        }
        val entry = pick.chapter
        val host = pick.transition?.let {
            Segment("host-${it.id}", runtimeString(R.string.playback_radio_transition), "", it.audioPath, it.durationMs, JobState.READY,
                entry.id, entry.segments.first().chapterTitle, voiceId = it.voiceId,
                generatedWithCloud = it.generatedWithCloud)
        }
        savePosition()
        startPlaylist(entry.episode, listOfNotNull(host) + entry.segments, 0L, true, host?.id)
    }

    private suspend fun playEpisode(episode: Episode, startId: String?, radio: Boolean) {
        savePosition()
        val saved = if (startId == null && !radio) app.repository.position(episode.id) else null
        val requested = startId ?: saved?.segmentId
        val firstIndex = episode.segments.indexOfFirst { it.id == requested && it.audioPath != null }.coerceAtLeast(0)
        val list = episode.segments.drop(firstIndex).takeWhile { it.audioPath != null }
        if (list.isEmpty()) {
            reportError(runtimeString(R.string.playback_requires_audio))
            return
        }
        val offset = saved?.positionMs?.takeIf {
            saved.segmentId == list.first().id && it < list.first().durationMs - 250
        } ?: 0L
        startPlaylist(episode, list, offset, radio)
    }

    private fun startPlaylist(
        episode: Episode, list: List<Segment>, offset: Long, radio: Boolean, hostId: String? = null,
    ) {
        playingEpisodeId = episode.id
        radioMode = radio
        hostSegmentId = hostId
        playlist = list
        error = null
        player.setMediaItems(list.map { it.mediaItem(episode) }, 0, offset)
        player.prepare()
        player.play()
        refreshState()
    }

    private fun appendReadySegments() {
        if (radioMode || playlist.isEmpty()) return
        val episode = episodes.firstOrNull { it.id == playingEpisodeId } ?: return
        val last = episode.segments.indexOfFirst { it.id == playlist.last().id }
        if (last == -1) return
        val added = episode.segments.drop(last + 1).takeWhile { it.audioPath != null }
        if (added.isEmpty()) return
        val ended = player.playbackState == Player.STATE_ENDED
        val shouldResume = ended && player.playWhenReady
        val firstNewIndex = playlist.size
        playlist = playlist + added
        player.addMediaItems(added.map { it.mediaItem(episode) })
        if (ended) {
            player.seekTo(firstNewIndex, 0L)
            if (shouldResume) player.play()
        }
    }

    private fun Segment.mediaItem(episode: Episode): MediaItem = MediaItem.Builder()
        .setUri(Uri.fromFile(File(requireNotNull(audioPath))))
        .setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setAlbumTitle(episode.title).build())
        .build()

    override fun onEvents(player: Player, events: Player.Events) {
        refreshState()
        if (events.contains(Player.EVENT_PLAY_WHEN_READY_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
            scope.launch { savePosition() }
        }
        if (radioMode && player.playbackState == Player.STATE_ENDED && player.playWhenReady && !advancingRadio) {
            advancingRadio = true
            scope.launch {
                try { playNextRadio() } finally { advancingRadio = false }
            }
        }
    }

    override fun onPlayerError(error: PlaybackException) {
        reportError(runtimeString(R.string.playback_segment_failed))
    }

    private suspend fun savePosition() {
        if (radioMode) return
        val id = playingEpisodeId ?: return
        val segment = player.currentMediaItem?.mediaId ?: return
        app.repository.savePosition(id, segment, player.currentPosition.coerceAtLeast(0L))
    }

    private fun setTimer(minutes: Int?) {
        timer?.cancel()
        player.volume = baseVolume()
        timerMinutes = minutes
        timer = minutes?.let {
            scope.launch {
                delay(it * 60_000L - 5_000L)
                repeat(20) { step ->
                    player.volume = baseVolume() * (19 - step) / 20f
                    delay(250)
                }
                player.pause()
                timerMinutes = null
                player.volume = baseVolume()
                savePosition()
                refreshState()
            }
        }
        refreshState()
    }

    private fun setNight(enabled: Boolean) {
        if (night == enabled) return
        if (enabled) normalSpeed = player.playbackParameters.speed
        night = enabled
        player.setPlaybackSpeed(if (night) minOf(normalSpeed, 0.9f) else normalSpeed)
        player.volume = baseVolume()
        refreshState()
    }

    private fun baseVolume(): Float = if (night) 0.85f else 1f

    private fun reportError(message: String) {
        error = message
        refreshState()
    }

    private fun refreshState() {
        val index = player.currentMediaItemIndex.coerceIn(0, playlist.size)
        val current = playlist.getOrNull(index)
        app.playback.value = PlaybackState(
            playingEpisodeId, player.currentMediaItem?.mediaId, player.isPlaying, radioMode,
            playlist.take(index).sumOf { it.durationMs } + player.currentPosition.coerceAtLeast(0L),
            playlist.sumOf { it.durationMs }, player.playbackParameters.speed, timerMinutes, error, night,
            current?.let(::voiceLabel),
            current?.chapterTitle?.takeIf(String::isNotBlank),
        )
    }

    private fun voiceLabel(segment: Segment): String? {
        val voice = if (segment.generatedWithCloud) "OpenRouter" else when (segment.voiceId) {
            KokoroSpeechEngine.DEFAULT_VOICE_ID -> "Sara"
            KokoroSpeechEngine.HOST_VOICE_ID -> "Nicola"
            "af_heart" -> "Heart"
            "am_adam" -> "Adam"
            else -> return null
        }
        val host = segment.id == hostSegmentId
        val female = !segment.generatedWithCloud &&
            (segment.voiceId == KokoroSpeechEngine.DEFAULT_VOICE_ID || segment.voiceId == "af_heart")
        val label = when {
            host && female -> R.string.playback_voice_host_female
            host -> R.string.playback_voice_host_male
            female -> R.string.playback_voice_narrator_female
            else -> R.string.playback_voice_narrator_male
        }
        return runtimeString(label, voice)
    }

    override fun onDestroy() {
        scope.cancel()
        session.release()
        player.release()
        app.playback.value = PlaybackState()
        super.onDestroy()
    }
}
