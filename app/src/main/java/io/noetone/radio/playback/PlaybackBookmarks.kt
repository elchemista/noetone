package io.noetone.radio.playback

import android.content.Context
import io.noetone.radio.data.RadioRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class RadioBookmark(
    val episodeId: String,
    val chapterId: String,
    val segmentId: String,
    val positionMs: Long,
    val playedChapterIds: Set<String>,
)

internal class PlaybackBookmarks(context: Context, private val repository: RadioRepository) {
    private val preferences = context.getSharedPreferences("playback-bookmarks", Context.MODE_PRIVATE)
    private val writes = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val podcastWrites = Mutex()

    val lastPodcastEpisodeId get() = preferences.getString("podcast_episode", null)

    fun radio(): RadioBookmark? {
        val episode = preferences.getString("radio_episode", null) ?: return null
        val chapter = preferences.getString("radio_chapter", null) ?: return null
        val segment = preferences.getString("radio_segment", null) ?: return null
        return RadioBookmark(
            episode, chapter, segment, preferences.getLong("radio_position", 0L),
            preferences.getStringSet("radio_played", emptySet()).orEmpty().toSet(),
        )
    }

    fun saveRadio(bookmark: RadioBookmark) {
        preferences.edit()
            .putString("radio_episode", bookmark.episodeId)
            .putString("radio_chapter", bookmark.chapterId)
            .putString("radio_segment", bookmark.segmentId)
            .putLong("radio_position", bookmark.positionMs)
            .putStringSet("radio_played", bookmark.playedChapterIds)
            .apply()
    }

    fun clearRadio() {
        preferences.edit().remove("radio_episode").remove("radio_chapter").remove("radio_segment")
            .remove("radio_position").remove("radio_played").apply()
    }

    // Keep captured writes ordered across service shutdown and recreation.
    fun savePodcast(episodeId: String, segmentId: String, positionMs: Long, finished: Boolean) = writes.launch {
        podcastWrites.withLock {
            if (finished) {
                repository.clearPosition(episodeId)
                if (lastPodcastEpisodeId == episodeId) preferences.edit().remove("podcast_episode").apply()
            } else {
                repository.savePosition(episodeId, segmentId, positionMs)
                preferences.edit().putString("podcast_episode", episodeId).apply()
            }
        }
    }
}
