package io.noetone.radio.studio

import android.content.Context
import android.os.SystemClock
import fi.iki.elonen.NanoHTTPD.Response.Status
import io.noetone.radio.R
import io.noetone.radio.data.GenerationJob
import io.noetone.radio.data.RadioRepository
import io.noetone.radio.runtimeString
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Owns the sole browser lease for this server instance. Room still checks the attempt on publication. */
internal class StudioSession(private val repository: RadioRepository, private val context: Context) {
    private val random = SecureRandom()
    private val mutex = Mutex()
    val code: String = random.nextInt(1_000_000).toString().padStart(6, '0')
    private val pairBy = now() + 10 * 60_000L
    private var attempts = 0
    private var token: String? = null
    private var sessionEnds = 0L
    private var lease: Lease? = null
    private val published = ArrayDeque<Pair<String, String>>()

    private data class Lease(val job: GenerationJob, var expires: Long, var uploading: Boolean = false)

    suspend fun pair(proposed: String): String = mutex.withLock {
        requireAvailable()
        if (++attempts > 8) fail(Status.TOO_MANY_REQUESTS, R.string.studio_pair_restart_for_code)
        if (!matches(code, proposed)) fail(Status.UNAUTHORIZED, R.string.studio_pair_wrong_code)
        val next = ByteArray(32).apply(random::nextBytes).joinToString("") { "%02x".format(it) }
        token = next
        sessionEnds = now() + 2 * 60 * 60_000L
        next
    }

    suspend fun authenticate(bearer: String): Unit = mutex.withLock { authenticateLocked(bearer) }

    suspend fun claim(bearer: String, episodeId: String): GenerationJob? = mutex.withLock {
        authenticateLocked(bearer)
        expireLeaseLocked()
        if (lease != null) fail(Status.CONFLICT, R.string.studio_busy_segment_assigned)
        // If a server shutdown races a Room commit, the resulting lease is still available for teardown.
        withContext(NonCancellable) {
            repository.prepareSpeech(episodeId)
            repository.claimNext(episodeId)?.also { lease = Lease(it, now() + LEASE_MS) }
        }
    }

    suspend fun heartbeat(bearer: String, id: String, attempt: String): Unit = mutex.withLock {
        requireLease(bearer, id, attempt).expires = now() + LEASE_MS
    }

    suspend fun reportFailure(bearer: String, id: String, attempt: String, retry: Boolean) = mutex.withLock {
        val active = requireLease(bearer, id, attempt)
        if (active.uploading) fail(Status.CONFLICT, R.string.studio_upload_in_progress)
        if (retry) repository.release(active.job)
        else repository.fail(active.job, context.runtimeString(R.string.studio_browser_synthesis_failed))
        lease = null
    }

    suspend fun beginUpload(bearer: String, id: String, attempt: String): GenerationJob? = mutex.withLock {
        authenticateLocked(bearer)
        if (id to attempt in published) return@withLock null
        val active = requireLease(bearer, id, attempt)
        if (active.uploading) fail(Status.CONFLICT, R.string.studio_upload_in_progress)
        active.uploading = true
        active.expires = now() + LEASE_MS
        active.job
    }

    suspend fun publish(bearer: String, job: GenerationJob, path: String, duration: Long): Unit = mutex.withLock {
        requireLease(bearer, job.id, job.attempt)
        if (!repository.complete(job, path, duration)) fail(Status.CONFLICT, R.string.studio_segment_changed)
        lease = null
        published.addLast(job.id to job.attempt)
        if (published.size > 64) published.removeFirst()
    }

    suspend fun endUpload(job: GenerationJob): Unit = mutex.withLock {
        lease?.takeIf { it.job.attempt == job.attempt }?.uploading = false
    }

    suspend fun expire() = mutex.withLock { expireLeaseLocked() }

    suspend fun close() = mutex.withLock {
        lease?.also { repository.release(it.job) }
        lease = null
        token = null
    }

    private fun requireAvailable() {
        if (token != null) fail(Status.CONFLICT, R.string.studio_already_paired)
        if (now() >= pairBy) fail(Status.FORBIDDEN, R.string.studio_code_expired)
    }

    private fun authenticateLocked(bearer: String) {
        val expected = token
        if (expected == null || now() >= sessionEnds || !matches(expected, bearer)) {
            fail(Status.UNAUTHORIZED, R.string.studio_pair_from_phone)
        }
    }

    private suspend fun requireLease(bearer: String, id: String, attempt: String): Lease {
        authenticateLocked(bearer)
        expireLeaseLocked()
        return lease?.takeIf { it.job.id == id && it.job.attempt == attempt }
            ?: fail(Status.CONFLICT, R.string.studio_segment_assignment_expired)
    }

    private suspend fun expireLeaseLocked() {
        val active = lease ?: return
        if (now() >= active.expires || now() >= sessionEnds) {
            repository.release(active.job)
            lease = null
        }
    }

    private fun matches(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())
    private fun now() = SystemClock.elapsedRealtime()

    companion object {
        private const val LEASE_MS = 120_000L
    }
}
