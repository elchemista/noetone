package io.noetone.radio.speech

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import android.system.Os
import io.noetone.radio.R
import io.noetone.radio.runtimeString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

class KokoroModelStore(context: Context) {
    internal val appContext = context.applicationContext
    private val directory = File(appContext.noBackupFilesDir, "models/kokoro/$MODEL_REVISION")
    internal val modelFile = File(directory, MODEL_NAME)

    val isInstalled: Boolean
        get() = modelFile.isFile && modelFile.length() == MODEL_BYTES

    val isBundled: Boolean
        get() = appContext.assets.list("kokoro")?.contains(MODEL_NAME) == true

    suspend fun installBundled(onProgress: (Float) -> Unit = {}) {
        provision(onProgress) { stagingFile ->
            appContext.assets.open("kokoro/$MODEL_NAME", AssetManager.ACCESS_STREAMING)
                .use { verifyAndCopy(it, stagingFile, onProgress) }
        }
    }

    suspend fun install(uri: Uri, onProgress: (Float) -> Unit = {}) {
        provision(onProgress) { stagingFile ->
            val input = appContext.contentResolver.openInputStream(uri)
                ?: throw IOException(appContext.runtimeString(R.string.kokoro_model_file_unreadable))
            input.use { verifyAndCopy(it, stagingFile, onProgress) }
        }
    }

    suspend fun download(onProgress: (Float) -> Unit = {}) {
        provision(onProgress) { stagingFile ->
            val connection = URL(MODEL_URL).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 20_000
                connection.setRequestProperty("Accept-Encoding", "identity")
                if (connection.responseCode != HttpsURLConnection.HTTP_OK) {
                    throw IOException(appContext.runtimeString(R.string.kokoro_download_http_error, connection.responseCode))
                }
                connection.inputStream.use { verifyAndCopy(it, stagingFile, onProgress) }
            } finally {
                connection.disconnect()
            }
        }
    }

    private suspend fun provision(
        onProgress: (Float) -> Unit,
        copy: suspend (File) -> Unit,
    ) = withContext(Dispatchers.IO) {
        installationLock.withLock {
            if (isInstalled) {
                onProgress(1f)
                return@withLock
            }
            val stagingDirectory = File(directory, "staging")
            stagingDirectory.mkdirs()
            val stagingFile = File(stagingDirectory, MODEL_NAME)
            stagingFile.delete()
            if (stagingDirectory.usableSpace < MODEL_BYTES + WORK_SPACE_BYTES) {
                throw IOException(appContext.runtimeString(R.string.kokoro_install_storage_low))
            }

            try {
                copy(stagingFile)
                currentCoroutineContext().ensureActive()
                verifyKokoroBundle(stagingFile, appContext)
                currentCoroutineContext().ensureActive()
                Os.rename(stagingFile.absolutePath, modelFile.absolutePath)
                onProgress(1f)
            } finally {
                stagingFile.delete()
                stagingDirectory.delete()
            }
        }
    }

    private suspend fun verifyAndCopy(
        input: InputStream,
        destination: File,
        onProgress: (Float) -> Unit,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var bytes = 0L
        var progress = -1
        destination.outputStream().use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                if (bytes > MODEL_BYTES) throw IOException(appContext.runtimeString(R.string.kokoro_wrong_model_size))
                output.write(buffer, 0, count)
                digest.update(buffer, 0, count)
                val percent = (bytes * 100 / MODEL_BYTES).toInt().coerceAtMost(99)
                if (percent > progress) {
                    progress = percent
                    onProgress(progress / 100f)
                }
            }
            if (bytes != MODEL_BYTES || !digest.digest().contentEquals(EXPECTED_DIGEST)) {
                throw IOException(appContext.runtimeString(R.string.kokoro_invalid_model_file))
            }
            output.fd.sync()
        }
    }

    companion object {
        const val MODEL_NAME = "kokoro_int8_fp16.litertlm"
        const val MODEL_BYTES = 294_783_298L
        const val MODEL_REVISION = "bf1c2405642aa310bd210205c22d3ae1abc253fb"
        const val MODEL_SHA256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1"
        const val MODEL_URL =
            "https://huggingface.co/litert-community/Kokoro-82M/resolve/$MODEL_REVISION/$MODEL_NAME"

        private const val WORK_SPACE_BYTES = 32 * 1024 * 1024L
        private val installationLock = Mutex()
        private val EXPECTED_DIGEST = MODEL_SHA256.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
