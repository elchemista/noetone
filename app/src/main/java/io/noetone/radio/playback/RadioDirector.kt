package io.noetone.radio.playback

import io.noetone.radio.data.Episode
import io.noetone.radio.data.Segment
import io.noetone.radio.data.Transition

internal data class RadioChapter(val episode: Episode, val segments: List<Segment>) {
    val id get() = segments.first().chapterId
    val tags get() = segments.first().tags.toSet()
    val calmness get() = segments.first().calmness
    val complexity get() = segments.first().complexity
}

internal val Episode.readyForRadio: List<RadioChapter>
    get() = segments.groupBy { it.chapterId }.values
        .filter { chapter -> chapter.first().radioEligible && chapter.all { it.audioPath != null } }
        .map { RadioChapter(this, it) }

internal class RadioDirector {
    private val played = mutableSetOf<String>()
    private var previous: RadioChapter? = null

    data class Pick(val chapter: RadioChapter, val transition: Transition?)

    fun restart() {
        played.clear()
        previous = null
    }

    fun restore(chapter: RadioChapter, playedChapterIds: Set<String>) {
        played.clear()
        played.addAll(playedChapterIds)
        played.add(chapter.id)
        previous = chapter
    }

    fun playedChapterIds(): Set<String> = played.toSet()

    fun next(episodes: List<Episode>, night: Boolean): Pick? {
        val prior = previous
        val next = episodes.asSequence().flatMap { it.readyForRadio.asSequence() }
            .filter { it.id !in played }
            .maxByOrNull {
                val affinity = prior?.tags?.intersect(it.tags)?.size ?: 0
                3 * affinity + if (night) 2 * it.calmness - it.complexity else 0
            } ?: return null
        val addHost = !night || played.size % 3 == 0
        val transition = if (addHost) transitionFor(episodes, prior?.id, next.id) else null
        played += next.id
        previous = next
        return Pick(next, transition)
    }

    private fun transitionFor(episodes: List<Episode>, from: String?, to: String): Transition? {
        val eligible = episodes.flatMap { it.transitions }.filter { !it.pending && it.audioPath != null }
        return eligible.firstOrNull { it.fromChapterId == from && it.toChapterId == to }
            ?: eligible.firstOrNull { it.fromChapterId == null && it.toChapterId == to }
            ?: eligible.firstOrNull { it.fromChapterId == null && it.toChapterId == null }
    }
}
