package io.noetone.radio.studio

import android.content.Context
import io.noetone.radio.R
import io.noetone.radio.speech.KokoroAudio
import io.noetone.radio.speech.PcmSegmentWriter
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val HEADER_SIZE = 44

/** The worker emits a conventional PCM WAV header and raw little-endian mono 24 kHz samples. */
internal suspend fun encodeBrowserWave(
    input: InputStream,
    length: Long,
    audioDirectory: File,
    attempt: String,
    pauseMs: Int,
    destination: File,
    context: Context,
): Long {
    if (length <= HEADER_SIZE || (length - HEADER_SIZE) % 2 != 0L) invalidWave()
    val source = DataInputStream(input)
    val header = ByteArray(HEADER_SIZE)
    source.readFully(header)
    val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    val dataSize = length - HEADER_SIZE
    if (!header.startsAt(0, "RIFF") || fields.getInt(4).toLong() + 8 != length ||
        !header.startsAt(8, "WAVEfmt ") || fields.getInt(16) != 16 ||
        fields.getShort(20).toInt() != 1 || fields.getShort(22).toInt() != 1 ||
        fields.getInt(24) != KokoroAudio.SAMPLE_RATE || fields.getInt(28) != KokoroAudio.SAMPLE_RATE * 2 ||
        fields.getShort(32).toInt() != 2 || fields.getShort(34).toInt() != 16 ||
        !header.startsAt(36, "data") || fields.getInt(40).toLong() != dataSize
    ) invalidWave()
    if (audioDirectory.usableSpace < length + 8L * 1024 * 1024) {
        fail(StorageFull, R.string.studio_upload_storage_low)
    }
    val pcm = File(audioDirectory, "kokoro-studio-$attempt.pcm")
    try {
        val gain = PcmSegmentWriter(pcm, context).use { writer ->
            val bytes = ByteArray(8192)
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var remaining = dataSize
            while (remaining > 0) {
                currentCoroutineContext().ensureActive()
                val count = minOf(remaining, bytes.size.toLong()).toInt()
                source.readFully(bytes, 0, count)
                buffer.position(0)
                writer.write(FloatArray(count / 2) { buffer.short / 32768f })
                remaining -= count
            }
            writer.finish(pauseMs)
        }
        return KokoroAudio.encode(pcm, destination, gain, context)
    } finally {
        pcm.delete()
    }
}

private fun ByteArray.startsAt(offset: Int, signature: String): Boolean =
    signature.indices.all { this[offset + it].toInt() == signature[it].code }

private fun invalidWave(): Nothing = fail(InvalidContent, R.string.studio_expected_pcm_wav)
