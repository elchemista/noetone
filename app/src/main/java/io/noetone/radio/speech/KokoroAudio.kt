package io.noetone.radio.speech

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import io.noetone.radio.R
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal class PcmSegmentWriter(destination: File, private val context: Context) : Closeable {
    private val output = destination.outputStream().buffered()
    private val buffer = ByteBuffer.allocate(8192).order(ByteOrder.LITTLE_ENDIAN)
    private var sampleCount = 0L
    private var peak = 0.0
    private var energy = 0.0

    fun write(samples: FloatArray) {
        for (sample in samples) {
            if (!sample.isFinite()) throw IOException(context.getString(R.string.kokoro_invalid_audio))
            val bounded = sample.coerceIn(-1f, 1f).toDouble()
            peak = maxOf(peak, abs(bounded))
            energy += bounded * bounded
            buffer.putShort((bounded * Short.MAX_VALUE).roundToInt().toShort())
            if (!buffer.hasRemaining()) flush()
        }
        sampleCount += samples.size
    }

    fun finish(pauseMillis: Int): Double {
        if (sampleCount == 0L || peak < 0.001) throw IOException(context.getString(R.string.kokoro_empty_audio))
        flush()
        val rms = sqrt(energy / sampleCount)
        val gain = min((0.1 / rms).coerceIn(0.25, 2.0), 0.89 / peak)
        var silentBytes = pauseMillis.toLong() * KokoroAudio.SAMPLE_RATE / 1000 * Short.SIZE_BYTES
        val silence = buffer.array()
        silence.fill(0)
        while (silentBytes > 0) {
            val count = min(silentBytes, silence.size.toLong()).toInt()
            output.write(silence, 0, count)
            silentBytes -= count
        }
        return gain
    }

    private fun flush() {
        output.write(buffer.array(), 0, buffer.position())
        buffer.clear()
    }

    override fun close() = output.close()
}

internal object KokoroAudio {
    const val SAMPLE_RATE = 24_000
    private const val BIT_RATE = 64_000
    private const val CODEC_WAIT_US = 10_000L
    private const val BUFFER_SIZE = 8192
    private val codecStall = 15.seconds

    suspend fun encode(pcm: File, destination: File, gain: Double, context: Context): Long {
        require(!destination.exists()) { context.getString(R.string.kokoro_audio_destination_exists) }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var completed = false
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, BUFFER_SIZE)
            }
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val muxer = MediaMuxer(destination.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                encodeSamples(pcm, codec, muxer, gain, context)
                muxer.stop()
            } finally {
                runCatching { muxer.release() }
            }
            val duration = mediaDuration(destination, context)
            completed = true
            return duration
        } finally {
            runCatching { codec.release() }
            if (!completed) destination.delete()
        }
    }

    private suspend fun encodeSamples(
        pcm: File,
        codec: MediaCodec,
        muxer: MediaMuxer,
        gain: Double,
        context: Context,
    ) {
        val bytes = ByteArray(BUFFER_SIZE)
        val source = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var sampleCount = 0L
        var remainingBytes = pcm.length()
        check(remainingBytes > 0 && remainingBytes % Short.SIZE_BYTES == 0L) { context.getString(R.string.kokoro_incomplete_pcm) }
        var inputEnded = false
        var outputEnded = false
        var lastProgress = TimeSource.Monotonic.markNow()
        DataInputStream(pcm.inputStream().buffered()).use { samples ->
            while (!outputEnded) {
                currentCoroutineContext().ensureActive()
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(CODEC_WAIT_US)
                    if (index >= 0) {
                        val output = checkNotNull(codec.getInputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                        output.clear()
                        val capacity = min(bytes.size, output.remaining()) and -2
                        check(capacity >= Short.SIZE_BYTES) { context.getString(R.string.kokoro_invalid_aac_buffer) }
                        val count = min(remainingBytes, capacity.toLong()).toInt()
                        val presentationUs = sampleCount * 1_000_000L / SAMPLE_RATE
                        if (count == 0) {
                            codec.queueInputBuffer(index, 0, 0, presentationUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            samples.readFully(bytes, 0, count)
                            source.position(0)
                            repeat(count / Short.SIZE_BYTES) {
                                output.putShort((source.short * gain).roundToInt()
                                    .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
                            }
                            codec.queueInputBuffer(index, 0, count, presentationUs, 0)
                            sampleCount += count / Short.SIZE_BYTES
                            remainingBytes -= count
                        }
                        lastProgress = TimeSource.Monotonic.markNow()
                    }
                }
                val index = codec.dequeueOutputBuffer(info, CODEC_WAIT_US)
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                    lastProgress = TimeSource.Monotonic.markNow()
                } else if (index >= 0) {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0) {
                        check(track >= 0) { context.getString(R.string.kokoro_aac_track_uninitialized) }
                        val output = checkNotNull(codec.getOutputBuffer(index))
                        muxer.writeSampleData(track, output, info)
                    }
                    outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                    lastProgress = TimeSource.Monotonic.markNow()
                }
                if (lastProgress.elapsedNow() > codecStall) throw IOException(context.getString(R.string.kokoro_audio_encoding_interrupted))
            }
        }
    }

    private fun mediaDuration(file: File, context: Context): Long {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.absolutePath)
            if (extractor.trackCount != 1) throw IOException(context.getString(R.string.kokoro_incomplete_audio_file))
            val format = extractor.getTrackFormat(0)
            if (format.getString(MediaFormat.KEY_MIME) != MediaFormat.MIMETYPE_AUDIO_AAC ||
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE) != SAMPLE_RATE ||
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != 1
            ) {
                throw IOException(context.getString(R.string.kokoro_incompatible_audio_file))
            }
            extractor.selectTrack(0)
            val durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000
            if (extractor.sampleTime < 0 || durationMs <= 0) throw IOException(context.getString(R.string.kokoro_empty_audio_file))
            return durationMs
        } finally {
            extractor.release()
        }
    }
}
