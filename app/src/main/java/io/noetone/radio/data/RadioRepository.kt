package io.noetone.radio.data

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import io.noetone.radio.speech.KokoroModelStore
import io.noetone.radio.speech.KokoroSpeechEngine
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.json.JSONArray

data class Episode(
    val id: String,
    val title: String,
    val description: String,
    val segments: List<Segment>,
    val transitions: List<Transition> = emptyList(),
    val chapters: List<Chapter> = emptyList(),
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
)

enum class JobState { QUEUED, RUNNING, READY, FAILED }

data class GenerationJob(
    val id: String,
    val attempt: String,
    val text: String,
    val voiceId: String = KokoroSpeechEngine.DEFAULT_VOICE_ID,
    val speed: Float = KokoroSpeechEngine.DEFAULT_SPEED,
    val pauseAfterMs: Int = KokoroSpeechEngine.DEFAULT_PAUSE_MS,
)

data class PlaybackPosition(val segmentId: String, val positionMs: Long)

class RadioRepository internal constructor(
    private val database: RadioDatabase,
    private val filesDir: File,
) {
    constructor(context: Context) : this(
        Room.databaseBuilder(context.applicationContext, RadioDatabase::class.java, "personal-radio.db").build(),
        context.filesDir,
    )

    private val dao = database.radioDao()
    private val editorialImporter = EditorialImporter(database, dao)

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
            )
        }
    }.distinctUntilChanged()

    suspend fun importText(title: String, text: String, radioEligible: Boolean = false): String =
        withContext(Dispatchers.Default) {
            require(text.isNotBlank()) { "Inserisci il testo da importare." }
            val cleanTitle = episodeTitle(title, text.lineSequence().first(String::isNotBlank))
            val segments = EditorialSegmenter.split(text)
            require(segments.isNotEmpty()) { "Il testo importato non contiene segmenti." }
            val episodeId = digestFields("text", cleanTitle, segments.joinToString(" "))
            val chapterId = digestFields(episodeId, "chapter-1")
            val generation = segments.map(::speechRecipe)
            val segmentRows = generation.mapIndexed { index, row ->
                SegmentRow(digestFields(chapterId, index.toString()), chapterId, index + 1, row.id)
            }

            database.withTransaction {
                dao.insertEpisode(EpisodeRow(episodeId, cleanTitle, "", System.currentTimeMillis()))
                dao.upsertChapter(ChapterRow(chapterId, episodeId, 1, "Capitolo 1", "", radioEligible))
                dao.insertGeneration(generation)
                dao.upsertSegments(segmentRows)
            }
            episodeId
        }

    suspend fun importJson(text: String, replaceConflicts: Boolean = false): String =
        editorialImporter.import(text, replaceConflicts)

    suspend fun importAudio(title: String, audioPath: String, durationMs: Long): String {
        require(durationMs > 0) { "La durata del file audio non è valida." }
        val file = verifiedPrivateAudio(audioPath)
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
        val cleanTitle = episodeTitle(title, "Episodio audio")
        val episodeId = digestFields("audio", cleanTitle, bytesDigest)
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
                dao.upsertChapter(ChapterRow(chapterId, episodeId, 1, "Capitolo 1", "", false))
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

    suspend fun claimNext(episodeId: String): GenerationJob? = database.withTransaction {
        val row = dao.nextQueued(episodeId) ?: dao.nextQueuedTransition(episodeId)
            ?: return@withTransaction null
        val attempt = UUID.randomUUID().toString()
        if (dao.claim(row.id, attempt) != 1) return@withTransaction null
        GenerationJob(row.id, attempt, row.text, row.voiceId, row.speed, row.pauseAfterMs)
    }

    suspend fun complete(job: GenerationJob, audioPath: String, durationMs: Long): Boolean {
        require(durationMs > 0) { "La durata del segmento non è valida." }
        val file = verifiedPrivateAudio(audioPath)
        return dao.complete(job.id, job.attempt, file.path, durationMs) == 1
    }

    suspend fun fail(job: GenerationJob, message: String) {
        dao.fail(job.id, job.attempt, message.take(240))
    }

    suspend fun release(job: GenerationJob) {
        dao.release(job.id, job.attempt)
    }

    suspend fun recoverInterrupted() = dao.recoverInterrupted()

    // Call before starting a new generation loop, with no active generation.
    suspend fun pruneInterruptedAudio() {
        val referenced = dao.readyAudioPaths().toHashSet()
        val generated = Regex("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}(?:\\.partial)?\\.m4a")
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

    suspend fun retryFailed(episodeId: String): Int = dao.retryFailed(episodeId)

    suspend fun position(episodeId: String): PlaybackPosition? =
        dao.position(episodeId)?.let { PlaybackPosition(it.segmentId, it.positionMs) }

    suspend fun savePosition(episodeId: String, segmentId: String, positionMs: Long) {
        database.withTransaction {
            if (dao.episodeContainsSegment(episodeId, segmentId)) {
                dao.upsertPosition(PlaybackPositionRow(episodeId, segmentId, positionMs.coerceAtLeast(0)))
            }
        }
    }

    private suspend fun verifiedPrivateAudio(audioPath: String): File = withContext(Dispatchers.IO) {
        val file = File(audioPath).canonicalFile
        val root = filesDir.canonicalFile
        require(file.toPath().startsWith(root.toPath()) && file.isFile && file.length() > 0) {
            "Il file audio locale manca o non è valido."
        }
        file
    }
}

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
    )
}

private fun LibraryRow.toChapter(): Chapter? = chapterId?.let {
    Chapter(it, requireNotNull(chapterTitle), chapterSummary.orEmpty(), radioEligible == true)
}

private fun TransitionLibraryRow.toTransition() =
    Transition(id, fromChapterId, toChapterId, audioPath, durationMs, state, pending, voiceId)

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
