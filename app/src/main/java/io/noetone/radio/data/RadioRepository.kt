package io.noetone.radio.data

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import io.noetone.radio.R
import io.noetone.radio.localizedContext
import io.noetone.radio.speech.KokoroModelStore
import io.noetone.radio.speech.KokoroSpeechEngine
import io.noetone.radio.speech.SpeechLanguage
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray

data class Episode(
    val id: String,
    val title: String,
    val description: String,
    val segments: List<Segment>,
    val transitions: List<Transition> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
    val languageTag: String = SpeechLanguage.ITALIAN.tag,
)

data class Chapter(val id: String, val title: String, val summary: String, val radioEligible: Boolean)

data class Segment(
    val id: String,
    val title: String,
    val text: String,
    val audioPath: String?,
    val durationMs: Long,
    val state: JobState,
    val chapterId: String = "",
    val chapterTitle: String = "",
    val radioEligible: Boolean = false,
    val failure: String? = null,
    val tags: List<String> = emptyList(),
    val calmness: Int = 3,
    val complexity: Int = 3,
    val voiceId: String? = null,
    val generatedWithCloud: Boolean = false,
)

data class Transition(
    val id: String,
    val fromChapterId: String?,
    val toChapterId: String?,
    val audioPath: String?,
    val durationMs: Long,
    val state: JobState,
    val pending: Boolean,
    val voiceId: String,
    val generatedWithCloud: Boolean = false,
)

enum class JobState { QUEUED, RUNNING, READY, FAILED }

const val KOKORO_ENGINE = "kokoro"

data class GenerationJob(
    val id: String,
    val attempt: String,
    val text: String,
    val voiceId: String = KokoroSpeechEngine.DEFAULT_VOICE_ID,
    val speed: Float = KokoroSpeechEngine.DEFAULT_SPEED,
    val pauseAfterMs: Int = KokoroSpeechEngine.DEFAULT_PAUSE_MS,
    val host: Boolean = false,
)

data class PlaybackPosition(val segmentId: String, val positionMs: Long)

class RadioRepository internal constructor(
    private val database: RadioDatabase,
    private val filesDir: File,
    private val messageContextProvider: () -> Context,
) {
    constructor(context: Context) : this(
        Room.databaseBuilder(context.applicationContext, RadioDatabase::class.java, "personal-radio.db")
            .addMigrations(speechEngineMigration)
            .build(),
        context.filesDir,
        { localizedContext(context.applicationContext) },
    )

    private val dao = database.radioDao()

    val episodes: Flow<List<Episode>> = combine(dao.observeLibrary(), dao.observeTransitions()) { library, transitions ->
        val transitionsByEpisode = transitions.groupBy(TransitionLibraryRow::episodeId)
        library.groupBy(LibraryRow::episodeId).map { (id, rows) ->
            val first = rows.first()
            val chapters = rows.distinctBy(LibraryRow::chapterId).mapNotNull(LibraryRow::toChapter)
            Episode(
                id,
                first.episodeTitle,
                first.description,
                rows.mapNotNull(LibraryRow::toSegment),
                transitionsByEpisode[id].orEmpty().map(TransitionLibraryRow::toTransition),
                chapters,
                first.languageTag,
            )
        }
    }.distinctUntilChanged()

    suspend fun importText(
        title: String,
        text: String,
        radioEligible: Boolean = false,
        language: SpeechLanguage = SpeechLanguage.ITALIAN,
        messageContext: Context = messageContextProvider(),
    ): String =
        withContext(Dispatchers.Default) {
            require(text.isNotBlank()) { messageContext.getString(R.string.data_import_text_required) }
            val cleanTitle = episodeTitle(title, text.lineSequence().first(String::isNotBlank))
            val segments = EditorialSegmenter.split(text, locale = Locale.forLanguageTag(language.tag))
            require(segments.isNotEmpty()) { messageContext.getString(R.string.data_import_text_empty) }
            val script = segments.joinToString(" ")
            val episodeId = if (language == SpeechLanguage.ITALIAN) {
                digestFields("text", cleanTitle, script)
            } else {
                digestFields("text", cleanTitle, script, language.tag)
            }
            val chapterId = digestFields(episodeId, "chapter-1")
            val generation = segments.map { speechRecipe(it, voiceId = language.narratorVoiceId) }
            val segmentRows = generation.mapIndexed { index, row ->
                SegmentRow(digestFields(chapterId, index.toString()), chapterId, index + 1, row.id)
            }

            database.withTransaction {
                val chapterTitle = when (language) {
                    SpeechLanguage.ITALIAN -> "Capitolo 1"
                    SpeechLanguage.ENGLISH -> "Chapter 1"
                }
                dao.insertEpisode(EpisodeRow(episodeId, cleanTitle, "", System.currentTimeMillis(), languageTag = language.tag))
                dao.upsertChapter(ChapterRow(chapterId, episodeId, 1, chapterTitle, "", radioEligible))
                val oldSegments = dao.segments(chapterId).associateBy { it.id }
                val jobs = mutableListOf<GenerationRow>()
                val newSegments = segmentRows.zip(generation).map { (segment, recipe) ->
                    val old = oldSegments[segment.id]
                    if (old != null && dao.generation(old.recipeId)?.matchesEditorialInput(recipe) == true) {
                        old
                    } else {
                        jobs.add(recipe)
                        segment
                    }
                }
                if (jobs.isNotEmpty()) dao.insertGeneration(jobs)
                dao.upsertSegments(newSegments)
            }
            episodeId
        }

    suspend fun importJson(
        text: String,
        replaceConflicts: Boolean = false,
        messageContext: Context = messageContextProvider(),
    ): String = EditorialImporter(database, dao, messageContext).import(text, replaceConflicts)

    suspend fun importAudio(
        title: String,
        audioPath: String,
        durationMs: Long,
        messageContext: Context = messageContextProvider(),
    ): String {
        require(durationMs > 0) { messageContext.getString(R.string.data_audio_invalid_duration) }
        val file = verifiedPrivateAudio(audioPath, messageContext)
        val bytesDigest = withContext(Dispatchers.IO) {
            file.inputStream().buffered().use { input ->
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
                digest.digest().toHex()
            }
        }
        val cleanTitle = episodeTitle(title, messageContext.getString(R.string.data_audio_default_episode_title))
        val episodeId = digestFields("audio", episodeTitle(title, "Episodio audio"), bytesDigest)
        val chapterId = digestFields(episodeId, "chapter-1")
        val recipeId = digestFields("imported-audio", bytesDigest)
        val row = GenerationRow(
            id = recipeId,
            text = "",
            voiceId = "",
            speed = 1f,
            pauseAfterMs = 0,
            state = JobState.READY,
            audioPath = file.path,
            durationMs = durationMs,
        )
        return withContext(NonCancellable) {
            val storedPath = database.withTransaction {
                dao.insertEpisode(EpisodeRow(episodeId, cleanTitle, "", System.currentTimeMillis()))
                if (dao.chapters(episodeId).none { it.id == chapterId }) {
                    val chapterTitle = messageContext.getString(R.string.data_audio_default_chapter_title)
                    dao.upsertChapter(ChapterRow(chapterId, episodeId, 1, chapterTitle, "", false))
                }
                dao.insertGeneration(listOf(row))
                dao.upsertSegments(listOf(SegmentRow(digestFields(chapterId, "0"), chapterId, 1, recipeId)))
                dao.audioPath(recipeId)
            }
            if (storedPath != file.path && file.name.startsWith("import-")) {
                withContext(Dispatchers.IO) { file.delete() }
            }
            episodeId
        }
    }

    suspend fun deleteChapter(episodeId: String, chapterId: String): Boolean = withContext(NonCancellable) {
        val removedAudio = database.withTransaction {
            if (dao.chapters(episodeId).none { it.id == chapterId }) return@withTransaction null
            val recipes = dao.segments(chapterId).map { it.recipeId } +
                dao.transitions(episodeId).filter {
                    it.fromChapterId == chapterId || it.toChapterId == chapterId
                }.map { it.recipeId }
            dao.deleteChapterTransitions(episodeId, chapterId)
            dao.deleteChapter(episodeId, chapterId)
            recipes.distinct().mapNotNull { recipeId ->
                val path = dao.audioPath(recipeId)
                path.takeIf { dao.deleteUnusedGeneration(recipeId) == 1 }
            }
        } ?: return@withContext false
        withContext(Dispatchers.IO) {
            val root = File(filesDir, "audio").canonicalFile.toPath()
            removedAudio.forEach { path ->
                val file = File(path).canonicalFile
                if (file.toPath().startsWith(root)) file.delete()
            }
        }
        true
    }

    suspend fun prepareSpeech(episodeId: String, engineKey: String = KOKORO_ENGINE) = database.withTransaction {
        val chapters = dao.chapters(episodeId)
        val chapterIds = chapters.map { it.id }.toSet()
        val replacements = mutableMapOf<Pair<String, Boolean>, String>()
        suspend fun replacement(id: String, host: Boolean): String {
            replacements[id to host]?.let { return it }
            val row = dao.generation(id) ?: return id
            if (row.engineKey == engineKey || row.state == JobState.READY || row.state == JobState.RUNNING) return id
            val recipe = if (engineKey == KOKORO_ENGINE) {
                speechRecipe(row.text, row.voiceId, row.speed, row.pauseAfterMs)
            } else {
                val fields = arrayOf(engineKey, host.toString(), row.text, row.speed.toString(), row.pauseAfterMs.toString())
                // Old Italian OpenRouter jobs keep their keys so previously generated audio remains reusable.
                val id = if (SpeechLanguage.fromVoiceId(row.voiceId) == SpeechLanguage.ENGLISH) {
                    digestFields(*fields, row.voiceId)
                } else {
                    digestFields(*fields)
                }
                GenerationRow(
                    id = id,
                    text = row.text,
                    voiceId = row.voiceId,
                    speed = row.speed,
                    pauseAfterMs = row.pauseAfterMs,
                    engineKey = engineKey,
                )
            }
            dao.insertGeneration(listOf(recipe))
            replacements[id to host] = recipe.id
            return recipe.id
        }
        for (chapter in chapters) {
            val updated = dao.segments(chapter.id).mapNotNull { segment ->
                val id = replacement(segment.recipeId, false)
                if (id == segment.recipeId) null else segment.copy(recipeId = id)
            }
            if (updated.isNotEmpty()) dao.upsertSegments(updated)
        }
        val transitions = dao.transitions(episodeId).filter {
            (it.fromChapterId == null || it.fromChapterId in chapterIds) &&
                (it.toChapterId == null || it.toChapterId in chapterIds)
        }.mapNotNull { transition ->
            val id = replacement(transition.recipeId, true)
            if (id == transition.recipeId) null else transition.copy(recipeId = id)
        }
        if (transitions.isNotEmpty()) dao.upsertTransitions(transitions)
        replacements.keys.map { it.first }.distinct().forEach { dao.deleteUnusedGeneration(it) }
    }

    suspend fun claimNext(episodeId: String, engineKey: String = KOKORO_ENGINE): GenerationJob? = database.withTransaction {
        val narration = dao.nextQueued(episodeId, engineKey)
        val row = narration ?: dao.nextQueuedTransition(episodeId, engineKey) ?: return@withTransaction null
        val attempt = UUID.randomUUID().toString()
        if (dao.claim(row.id, attempt) != 1) return@withTransaction null
        GenerationJob(row.id, attempt, row.text, row.voiceId, row.speed, row.pauseAfterMs, host = narration == null)
    }

    suspend fun complete(job: GenerationJob, audioPath: String, durationMs: Long): Boolean {
        require(durationMs > 0) { messageContextProvider().getString(R.string.data_segment_invalid_duration) }
        val file = verifiedPrivateAudio(audioPath)
        return dao.complete(job.id, job.attempt, file.path, durationMs) == 1
    }

    suspend fun fail(job: GenerationJob, message: String) {
        dao.fail(job.id, job.attempt, message.take(240))
    }

    suspend fun release(job: GenerationJob) {
        dao.release(job.id, job.attempt)
    }

    suspend fun recoverInterrupted() =
        dao.recoverInterrupted(messageContextProvider().getString(R.string.data_cloud_outcome_unknown))

    // Call before starting a new generation loop, with no active generation.
    suspend fun pruneInterruptedAudio() {
        val referenced = dao.readyAudioPaths().toHashSet()
        val generated = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?:\\.partial)?\\.(m4a|mp3|wav|aac|ogg|flac)")
        val directory = File(filesDir, "audio")
        withContext(Dispatchers.IO) {
            directory.listFiles().orEmpty().forEach { file ->
                val isStagedPcm = file.name.startsWith("kokoro-") && file.extension == "pcm"
                if ((isStagedPcm || generated.matches(file.name)) && file.canonicalPath !in referenced) {
                    file.delete()
                }
            }
        }
    }

    suspend fun retryFailed(episodeId: String, engineKey: String = KOKORO_ENGINE): Int =
        dao.retryFailed(episodeId, engineKey)

    suspend fun position(episodeId: String): PlaybackPosition? =
        dao.position(episodeId)?.let { PlaybackPosition(it.segmentId, it.positionMs) }

    val positions: Flow<Map<String, PlaybackPosition>> = dao.observePositions().map { rows ->
        rows.associate { it.episodeId to PlaybackPosition(it.segmentId, it.positionMs) }
    }

    suspend fun clearPosition(episodeId: String) = dao.clearPosition(episodeId)

    suspend fun savePosition(episodeId: String, segmentId: String, positionMs: Long) {
        database.withTransaction {
            if (dao.episodeContainsSegment(episodeId, segmentId)) {
                dao.upsertPosition(PlaybackPositionRow(episodeId, segmentId, positionMs.coerceAtLeast(0)))
            }
        }
    }

    private suspend fun verifiedPrivateAudio(
        audioPath: String,
        messageContext: Context = messageContextProvider(),
    ): File = withContext(Dispatchers.IO) {
        val file = File(audioPath).canonicalFile
        val root = filesDir.canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file.isFile && file.length() > 0) {
            messageContext.getString(R.string.data_local_audio_invalid)
        }
        file
    }
}

private val speechEngineMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE generation ADD COLUMN engineKey TEXT NOT NULL DEFAULT 'kokoro'")
    }
}

internal fun GenerationRow.matchesEditorialInput(other: GenerationRow): Boolean =
    text == other.text && voiceId == other.voiceId && speed == other.speed && pauseAfterMs == other.pauseAfterMs

private fun LibraryRow.toSegment(): Segment? {
    val id = segmentId ?: return null
    val title = requireNotNull(chapterTitle)
    return Segment(
        id = id,
        title = "$title · $segmentOrder",
        text = requireNotNull(text),
        audioPath = audioPath,
        durationMs = durationMs ?: 0,
        state = requireNotNull(state),
        chapterId = requireNotNull(chapterId),
        chapterTitle = title,
        radioEligible = radioEligible == true,
        failure = error,
        tags = tags?.let(::JSONArray)?.let { values -> (0 until values.length()).map(values::getString) }.orEmpty(),
        calmness = calmness ?: 3,
        complexity = complexity ?: 3,
        voiceId = voiceId?.takeIf(String::isNotEmpty),
        generatedWithCloud = engineKey != null && engineKey != KOKORO_ENGINE,
    )
}

private fun LibraryRow.toChapter(): Chapter? = chapterId?.let {
    Chapter(it, requireNotNull(chapterTitle), chapterSummary.orEmpty(), radioEligible == true)
}

private fun TransitionLibraryRow.toTransition() =
    Transition(id, fromChapterId, toChapterId, audioPath, durationMs, state, pending, voiceId, engineKey != KOKORO_ENGINE)

internal fun speechRecipe(
    text: String,
    voiceId: String = KokoroSpeechEngine.DEFAULT_VOICE_ID,
    speed: Float = KokoroSpeechEngine.DEFAULT_SPEED,
    pauseAfterMs: Int = KokoroSpeechEngine.DEFAULT_PAUSE_MS,
): GenerationRow {
    val id = digestFields(
        "kokoro-android",
        KokoroModelStore.MODEL_SHA256,
        KokoroSpeechEngine.REVISION,
        voiceId,
        speed.toString(),
        pauseAfterMs.toString(),
        text,
    )
    return GenerationRow(id, text, voiceId, speed, pauseAfterMs)
}

internal fun episodeTitle(title: String, fallback: String): String =
    title.trim().ifEmpty { fallback.trim().take(120) }

internal fun digestFields(vararg fields: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    for (field in fields) {
        val bytes = field.toByteArray(Charsets.UTF_8)
        digest.update(bytes.size.toString().toByteArray(Charsets.US_ASCII))
        digest.update(':'.code.toByte())
        digest.update(bytes)
    }
    return digest.digest().toHex()
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
