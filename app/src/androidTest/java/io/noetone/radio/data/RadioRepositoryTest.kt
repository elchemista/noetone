package io.noetone.radio.data

import android.content.res.Configuration
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.noetone.radio.R
import io.noetone.radio.speech.SpeechLanguage
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RadioRepositoryTest {
    private lateinit var database: RadioDatabase
    private lateinit var privateDir: File
    private lateinit var repository: RadioRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, RadioDatabase::class.java).build()
        privateDir = File(context.cacheDir, "repo-test-${UUID.randomUUID()}").apply { mkdir() }
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.ITALIAN) }
        repository = RadioRepository(database, privateDir) { context.createConfigurationContext(config) }
    }

    @After
    fun tearDown() {
        database.close()
        privateDir.deleteRecursively()
    }

    @Test
    fun expiredAttemptCannotPublishAndEquivalentSegmentsReuseAudio() = runBlocking {
        val text = "L'acqua scorre lentamente verso il mare."
        val episode = repository.importText("Fiumi", text, radioEligible = true)
        val secondEpisode = repository.importText("Acqua", text.replace(" ", "\u00A0"))
        assertEquals(episode, repository.importText("Fiumi", text, radioEligible = true))
        val attempts = listOf(
            async { repository.claimNext(episode) },
            async { repository.claimNext(secondEpisode) },
        ).awaitAll()
        val interrupted = attempts.filterNotNull().single()

        repository.recoverInterrupted()
        val replacement = checkNotNull(repository.claimNext(episode))
        assertEquals(interrupted.id, replacement.id)
        assertNotEquals(interrupted.attempt, replacement.attempt)
        val file = File(privateDir, "asset.m4a").apply { writeBytes(byteArrayOf(1)) }
        assertFalse(repository.complete(interrupted, file.path, 1_000))
        assertTrue(repository.complete(replacement, file.path, 1_000))
        assertNull(repository.claimNext(secondEpisode))

        val saved = repository.episodes.first()
        assertEquals(2, saved.size)
        assertEquals(setOf(file.canonicalPath), saved.flatMap(Episode::segments).map(Segment::audioPath).toSet())
        val first = saved.single { it.id == episode }
        assertTrue(first.segments.single().radioEligible)
        repository.savePosition(episode, first.segments.single().id, 100)
        assertEquals(100L, repository.position(episode)?.positionMs)
    }

    @Test
    fun incrementalIndexPreservesOrderAndRejectsUnapprovedRevision() = runBlocking {
        val index = packet(
            """
            {"id":"start","order":1,"title":"Inizio","segments":[]},
            {"id":"middle","order":2,"title":"Seconda parte","segments":[]},
            {"id":"end","order":3,"title":"Fine","segments":[]}
            """,
        )
        val end = packet(chapter("end", "Fine", "Questo è l'ultimo capitolo."))
        val start = packet(chapter("start", "Inizio", "Questo è il primo capitolo."))
        val id = repository.importJson(index)
        assertEquals(id, repository.importJson(end))
        assertEquals(id, repository.importJson(start))
        assertEquals(id, repository.importJson(end))
        val episode = repository.episodes.first().single()
        assertEquals(listOf("Inizio", "Seconda parte", "Fine"), episode.chapters.map(Chapter::title))
        assertEquals(listOf("Inizio", "Fine"), episode.segments.map(Segment::chapterTitle))

        val revision = packet(chapter("start", "Inizio", "Frase corretta."))
        val rejected = runCatching { repository.importJson(revision) }.exceptionOrNull()
        assertTrue(rejected is ImportConflictException)
        val malformed = end.replace("\"schema_version\"", "schema_version")
        val invalid = runCatching { repository.importJson(malformed) }.exceptionOrNull()
        assertTrue(invalid is IllegalArgumentException && invalid !is ImportConflictException)
        assertEquals(episode, repository.episodes.first().single())
        assertEquals(id, repository.importJson(revision, replaceConflicts = true))
        assertEquals("Frase corretta.", repository.episodes.first().single().segments.first().text)
    }

    @Test
    fun transitionReferencesResolveAfterItsTargetIsImported() = runBlocking {
        val first = chapter("start", "Inizio", "Ascoltiamo il fiume.")
        val transition = """{"id":"intro","from":"start","to":"end","role":"host","text":"Proseguiamo verso il mare."}"""
        val id = repository.importJson(packet(first, transition))
        assertTrue(repository.episodes.first().single().transitions.single().pending)
        repository.importJson(packet(chapter("end", "Fine", "Il fiume raggiunge il mare.")))
        val episode = repository.episodes.first().single()
        val resolved = episode.transitions.single()
        assertFalse(resolved.pending)
        assertEquals(episode.chapters.first().id, resolved.fromChapterId)
        assertEquals(episode.chapters.last().id, resolved.toChapterId)

        val startJob = checkNotNull(repository.claimNext(id))
        assertEquals("if_sara", startJob.voiceId)
        repository.fail(startJob, "Errore temporaneo")
        val endJob = checkNotNull(repository.claimNext(id))
        assertEquals("if_sara", endJob.voiceId)
        repository.fail(endJob, "Errore temporaneo")
        assertEquals("im_nicola", repository.claimNext(id)?.voiceId)
    }

    @Test
    fun deletingChapterClearsBookmarkAndRemovesOnlyUnsharedAudio() = runBlocking {
        val text = "L’acqua raggiunge il mare."
        val firstId = repository.importText("Il fiume", text)
        val secondId = repository.importText("Il mare", text)
        val library = repository.episodes.first().associateBy { it.id }
        val first = library.getValue(firstId)
        val second = library.getValue(secondId)
        val narration = checkNotNull(repository.claimNext(firstId))
        val audio = File(File(privateDir, "audio").apply { mkdir() }, "shared.m4a").apply { writeBytes(byteArrayOf(1)) }
        assertTrue(repository.complete(narration, audio.path, 1_000))
        repository.savePosition(firstId, first.segments.single().id, 200)

        assertTrue(repository.deleteChapter(firstId, first.chapters.single().id))
        assertNull(repository.position(firstId))
        assertTrue(audio.exists())
        assertEquals(audio.canonicalPath, repository.episodes.first().single { it.id == secondId }.segments.single().audioPath)

        assertTrue(repository.deleteChapter(secondId, second.chapters.single().id))
        assertFalse(audio.exists())
        assertTrue(repository.episodes.first().all { it.chapters.isEmpty() })
    }

    @Test
    fun cloudAttemptsStaySeparateFromTheLocalQueueAndRecoverAsFailed() = runBlocking {
        val first = repository.importText("Episodio cloud", "Un breve testo italiano.")
        val second = repository.importText("Episodio locale", "Un breve testo italiano.")
        val engine = "openrouter:test"
        repository.prepareSpeech(first, engine)
        assertEquals(first, repository.importText("Episodio cloud", "Un breve testo italiano."))
        assertNull(repository.claimNext(first))
        val local = checkNotNull(repository.claimNext(second))
        val cloud = checkNotNull(repository.claimNext(first, engine))
        assertNotEquals(local.id, cloud.id)

        repository.recoverInterrupted()
        assertEquals(cloud.text, repository.episodes.first().single { it.id == first }.segments.single().text)
        assertEquals(JobState.FAILED, repository.episodes.first().single { it.id == first }.segments.single().state)
        assertNull(repository.claimNext(first, engine))
        assertEquals(local.id, repository.claimNext(second)?.id)
    }

    @Test
    fun removingChapterInvalidatesItsInFlightAttempt() = runBlocking {
        val episode = repository.importText("Prova", "Un solo segmento.")
        val chapter = repository.episodes.first().single().chapters.single()
        val job = checkNotNull(repository.claimNext(episode))
        assertTrue(repository.deleteChapter(episode, chapter.id))
        val audio = File(privateDir, "temporary.m4a").apply { writeBytes(byteArrayOf(1)) }
        assertFalse(repository.complete(job, audio.path, 1_000))
        assertNull(repository.claimNext(episode))
    }

    @Test
    fun textImportSelectsTheVoiceWithoutChangingLegacyItalianIdentity() = runBlocking {
        val text = "A radio story."
        val italianId = repository.importText("Radio", text)
        val englishId = repository.importText("Radio", text, language = SpeechLanguage.ENGLISH)
        assertEquals(digestFields("text", "Radio", text), italianId)
        assertNotEquals(italianId, englishId)
        assertEquals(englishId, repository.importText("Radio", text, language = SpeechLanguage.ENGLISH))
        val episodes = repository.episodes.first().associateBy(Episode::id)
        assertEquals("it", episodes.getValue(italianId).languageTag)
        assertEquals("en", episodes.getValue(englishId).languageTag)
        assertEquals("Chapter 1", episodes.getValue(englishId).chapters.single().title)
        val italian = checkNotNull(repository.claimNext(italianId))
        val english = checkNotNull(repository.claimNext(englishId))
        assertEquals("if_sara", italian.voiceId)
        assertEquals("af_heart", english.voiceId)
        assertNotEquals(italian.id, english.id)
    }

    @Test
    fun englishEditorialImportDefaultsNarratorAndHostAndRejectsMismatchedVoice() = runBlocking {
        val chapters = chapter("start", "The river", "The river reaches the sea.")
        val transition = """{"id":"intro","from":null,"to":"start","role":"host","text":"Welcome to the river."}"""
        val english = packet(chapters, transition, language = "en-US")
        val mismatch = JSONObject(english).apply { getJSONObject("episode").put("narrator_voice", "if_sara") }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val englishConfig = Configuration(context.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        val englishMessages = context.createConfigurationContext(englishConfig)
        val rejected = runCatching {
            repository.importJson(mismatch.toString(), messageContext = englishMessages)
        }.exceptionOrNull()
        assertTrue(rejected is IllegalArgumentException && rejected !is ImportConflictException)
        assertEquals(
            englishMessages.getString(R.string.editorial_incompatible_voice, "if_sara", "en", "af_heart", "am_adam"),
            rejected?.message,
        )
        assertTrue(repository.episodes.first().isEmpty())

        val englishId = repository.importJson(english)
        val italianId = repository.importJson(packet(chapters, transition))
        assertNotEquals(italianId, englishId)
        assertEquals("en-US", repository.episodes.first().single { it.id == englishId }.languageTag)
        val narrator = checkNotNull(repository.claimNext(englishId))
        assertEquals("af_heart", narrator.voiceId)
        val host = checkNotNull(repository.claimNext(englishId))
        assertTrue(host.host)
        assertEquals("am_adam", host.voiceId)
    }

    private fun packet(chapters: String, transitions: String = "", language: String = "it") = """
        {"schema_version":1,"language":"$language","episode":{"id":"fiumi","title":"Fiumi"},
        "chapters":[$chapters],"transitions":[$transitions]}
    """

    private fun chapter(id: String, title: String, text: String) = """
        {"id":"$id","title":"$title","radio_eligible":true,
        "segments":[{"id":"segment-1","order":1,"text":"$text"}]}
    """
}
