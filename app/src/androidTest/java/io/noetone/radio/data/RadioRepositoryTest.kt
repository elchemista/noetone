package io.noetone.radio.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
        repository = RadioRepository(database, privateDir)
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

    private fun packet(chapters: String, transitions: String = "") = """
        {"schema_version":1,"language":"it","episode":{"id":"fiumi","title":"Fiumi"},
        "chapters":[$chapters],"transitions":[$transitions]}
    """

    private fun chapter(id: String, title: String, text: String) = """
        {"id":"$id","title":"$title","radio_eligible":true,
        "segments":[{"id":"segment-1","order":1,"text":"$text"}]}
    """
}
