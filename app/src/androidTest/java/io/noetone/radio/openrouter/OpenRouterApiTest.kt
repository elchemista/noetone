package io.noetone.radio.openrouter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.noetone.radio.R
import io.noetone.radio.localizedContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OpenRouterApiTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun catalogUsesProviderCapabilitiesAndKnownFormats() {
        val catalog = JSONObject(
            """
            {"data":[{"id":"test/tts","name":"Test","endpoints":[
                {"provider_slug":"wav-provider","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"values":["english","it_voice"]},
                    "response_format":{"values":["pcm","wav"]}
                }}]},
                {"provider_slug":"pcm-provider","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"values":["it_voice"]},
                    "response_format":{"values":["pcm"]}
                }}]}
            ]}]}
            """.trimIndent(),
        )
        val prices = JSONObject(
            """{"data":[{"id":"test/tts","pricing":{"prompt":"0.00001","completion":"0"}}]}"""
        ).parseSpeechPrices()
        val route = catalog.parseSpeechCatalog(prices).single()
        assertEquals("wav-provider", route.provider)
        assertEquals("wav", route.format)
        assertEquals(listOf("it_voice", "english"), route.voices)
        assertTrue(route.price!!.formatLabel(localizedContext(context)).contains("USD 0.01"))
    }

    @Test
    fun speechSendsOnlyToPinnedProviderAndValidatesDownloadedAudio() = runBlocking {
        val requests = AtomicInteger()
        val api = OpenRouterApi(
            context,
            OkHttpClient.Builder().addInterceptor { chain ->
                requests.incrementAndGet()
                val request = chain.request()
                assertEquals("https://openrouter.ai/api/v1/audio/speech", request.url.toString())
                assertEquals("POST", request.method)
                assertEquals("Bearer fake-key-for-test", request.header("Authorization"))
                val requestBody = checkNotNull(request.body)
                assertTrue(requestBody.isOneShot())
                val body = JSONObject(Buffer().also(requestBody::writeTo).readUtf8())
                assertEquals("Voce di prova.", body.getString("input"))
                assertEquals("voce-raccordi", body.getString("voice"))
                assertEquals("wav", body.getString("response_format"))
                assertFalse(body.has("speed"))
                val routing = body.getJSONObject("provider")
                assertFalse(routing.getBoolean("allow_fallbacks"))
                assertEquals("pinned", routing.getJSONArray("only").getString(0))
                response(request, 200, wav().toResponseBody("audio/wav".toMediaType()))
            }.build(),
        )
        val file = tempFile()
        try {
            val duration = api.speech(authorization(), "Voce di prova.", "im_nicola", 0.95f, file)
            assertEquals(1, requests.get())
            assertTrue(duration in 990..1010)
        } finally {
            file.delete()
        }
    }

    @Test
    fun providerErrorIsNotRetriedAndRecipeDoesNotDependOnCredential() = runBlocking {
        val requests = AtomicInteger()
        val api = OpenRouterApi(
            context,
            OkHttpClient.Builder().addInterceptor { chain ->
                requests.incrementAndGet()
                response(chain.request(), 503, "{}".toResponseBody("application/json".toMediaType()))
            }.build(),
        )
        val first = authorization()
        val rotated = OpenRouterAuthorization("rotated-key-for-test", first.selection)
        assertEquals(first.recipeKey, rotated.recipeKey)
        val changedVoice = first.selection.copy(hostVoice = first.selection.narratorVoice)
        assertNotEquals(first.recipeKey, OpenRouterAuthorization("rotated-key-for-test", changedVoice).recipeKey)
        val file = tempFile()
        try {
            val error = runCatching { api.speech(first, "Prova.", "if_sara", 1f, file) }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals(localizedContext(context).getString(R.string.openrouter_incomplete_speech_response), error?.message)
            assertEquals(1, requests.get())
            assertEquals(0L, file.length())
        } finally {
            file.delete()
        }
    }

    private fun authorization(): OpenRouterAuthorization = OpenRouterAuthorization(
        "fake-key-for-test",
        OpenRouterSelection(
            OpenRouterRoute("test/tts", "Test TTS", "pinned", "Pinned", "wav", listOf("narrazione", "voce-raccordi")),
            "narrazione",
            "voce-raccordi",
        ),
    )

    private fun response(request: Request, code: Int, body: ResponseBody): Response =
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("Mock").body(body).build()

    private fun tempFile(): File = File.createTempFile(
        "openrouter-test", ".wav", InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
    )

    private fun wav(): ByteArray {
        val sampleBytes = 24_000 * 2
        return ByteBuffer.allocate(44 + sampleBytes).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + sampleBytes)
            put("WAVEfmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(24_000)
            putInt(48_000)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(sampleBytes)
        }.array()
    }
}
