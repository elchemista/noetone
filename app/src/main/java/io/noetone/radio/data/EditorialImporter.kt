package io.noetone.radio.data

import androidx.room.withTransaction
import io.noetone.radio.speech.KokoroSpeechEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal class EditorialImporter(private val database: RadioDatabase, private val dao: RadioDao) {
    suspend fun import(source: String, replaceConflicts: Boolean): String {
        val content = withContext(Dispatchers.Default) { EditorialPackage.parse(source) }
        val episodeId = digestFields("editorial-v1", content.id)
        database.withTransaction {
            val stored = dao.episode(episodeId)
            val narrator = content.narratorVoice ?: stored?.narratorVoice ?: KokoroSpeechEngine.DEFAULT_VOICE_ID
            val host = content.hostVoice ?: stored?.hostVoice ?: KokoroSpeechEngine.HOST_VOICE_ID
            dao.upsertEpisode(
                EpisodeRow(
                    id = episodeId,
                    title = content.title,
                    description = content.description ?: stored?.description.orEmpty(),
                    createdAtMs = stored?.createdAtMs ?: System.currentTimeMillis(),
                    languageTag = content.languageTag,
                    tags = mergeArrays(stored?.tags, content.tags),
                    sources = mergeArrays(stored?.sources, content.sources),
                    narratorVoice = narrator,
                    hostVoice = host,
                )
            )
            mergeChapters(episodeId, content.chapters, narrator, replaceConflicts)
            mergeTransitions(episodeId, content.transitions, host, replaceConflicts)
        }
        return episodeId
    }

    private suspend fun mergeChapters(
        episodeId: String,
        chapters: List<EditorialChapter>,
        voice: String,
        replaceConflicts: Boolean,
    ) {
        val existing = dao.chapters(episodeId).associateBy(ChapterRow::id)
        val merged = existing.toMutableMap()
        val highestOrder = (existing.values.map(ChapterRow::sortOrder) + chapters.mapNotNull(EditorialChapter::order))
            .maxOrNull() ?: 0
        var nextOrder = highestOrder.toLong() + 1
        for (incoming in chapters) {
            val id = digestFields(episodeId, incoming.id)
            val old = existing[id]
            val order = incoming.order ?: old?.sortOrder ?: (nextOrder++).let {
                require(it <= Int.MAX_VALUE) { "L'ordine dei capitoli supera il limite consentito." }
                it.toInt()
            }
            if (old != null && old.sortOrder != order && !replaceConflicts) {
                throw ImportConflictException("È cambiato l'ordine del capitolo «${incoming.title}».")
            }
            val chapter = ChapterRow(
                id = id,
                episodeId = episodeId,
                sortOrder = order,
                title = incoming.title,
                summary = incoming.summary ?: old?.summary.orEmpty(),
                radioEligible = incoming.radioEligible ?: (old?.radioEligible == true),
                tags = incoming.tags ?: old?.tags ?: "[]",
                complexity = incoming.complexity ?: old?.complexity ?: 3,
                calmness = incoming.calmness ?: old?.calmness ?: 3,
            )
            dao.upsertChapter(chapter)
            mergeSegments(chapter, incoming.segments, voice, replaceConflicts)
            merged[id] = chapter
        }
        require(merged.values.map(ChapterRow::sortOrder).toSet().size == merged.size) {
            "Più capitoli occupano lo stesso numero nell'indice. Correggi l'ordine nel pacchetto."
        }
    }

    private suspend fun mergeSegments(
        chapter: ChapterRow,
        segments: List<EditorialSegment>,
        voice: String,
        replaceConflicts: Boolean,
    ) {
        if (segments.isEmpty()) return
        val existing = dao.segments(chapter.id).associateBy(SegmentRow::id)
        val merged = existing.toMutableMap()
        val jobs = mutableListOf<GenerationRow>()
        val updated = segments.map { incoming ->
            val id = digestFields(chapter.id, incoming.id)
            val recipe = speechRecipe(
                text = incoming.text,
                voiceId = voice,
                speed = incoming.speed ?: KokoroSpeechEngine.DEFAULT_SPEED,
                pauseAfterMs = incoming.pauseAfterMs ?: KokoroSpeechEngine.DEFAULT_PAUSE_MS,
            )
            val updated = SegmentRow(id, chapter.id, incoming.order, recipe.id)
            val old = existing[id]
            if (old != null && old != updated && !replaceConflicts) {
                throw ImportConflictException("È cambiato il segmento «${incoming.id}» in «${chapter.title}».")
            }
            jobs.add(recipe)
            merged[id] = updated
            updated
        }
        require(merged.values.map(SegmentRow::sortOrder).toSet().size == merged.size) {
            "Più segmenti occupano la stessa posizione in «${chapter.title}»."
        }
        dao.insertGeneration(jobs)
        dao.upsertSegments(updated)
    }

    private suspend fun mergeTransitions(
        episodeId: String,
        transitions: List<EditorialTransition>,
        voice: String,
        replaceConflicts: Boolean,
    ) {
        if (transitions.isEmpty()) return
        val existing = dao.transitions(episodeId).associateBy(TransitionRow::id)
        val jobs = mutableListOf<GenerationRow>()
        val updated = transitions.map { incoming ->
            val id = digestFields(episodeId, "transition", incoming.id)
            val recipe = speechRecipe(incoming.text, voice)
            val row = TransitionRow(
                id = id,
                episodeId = episodeId,
                fromChapterId = incoming.from?.let { digestFields(episodeId, it) },
                toChapterId = incoming.to?.let { digestFields(episodeId, it) },
                recipeId = recipe.id,
            )
            val old = existing[id]
            if (old != null && old != row && !replaceConflicts) {
                throw ImportConflictException("È cambiato il raccordo «${incoming.id}».")
            }
            jobs.add(recipe)
            row
        }
        dao.insertGeneration(jobs)
        dao.upsertTransitions(updated)
    }
}

private fun mergeArrays(first: String?, second: String?): String {
    if (first == null) return second ?: "[]"
    if (second == null) return first
    val values = listOf(JSONArray(first), JSONArray(second)).flatMap { array ->
        (0 until array.length()).map(array::get)
    }
    return JSONArray(values.distinctBy(Any::toString)).toString()
}
