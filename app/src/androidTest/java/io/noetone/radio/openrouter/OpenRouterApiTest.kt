package io.noetone.radio.openrouter

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.noetone.radio.R
import io.noetone.radio.localizedContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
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
import org.junit.Assert.assertNull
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
        assertTrue(route.priceLabel(localizedContext(context))!!.contains("USD 0.01"))
    }

    @Test
    fun catalogPricingUsesThePublishedBillingUnits() {
        val strings = localizedContext(context)
        fun label(model: String, input: String, output: String) =
            OpenRouterPrice(input.toBigDecimal(), output.toBigDecimal()).formatLabel(strings, model)

        assertEquals(
            strings.getString(R.string.openrouter_catalog_utf8, "USD 0.015"),
            label("fish-audio/s2.1-pro", "0.000015", "0"),
        )
        assertEquals(
            strings.getString(R.string.openrouter_catalog_text_audio_tokens, "USD 0.5", "USD 10"),
            label("google/gemini-2.5-flash-tts", "0.0000005", "0.00001"),
        )
        assertEquals(
            strings.getString(R.string.openrouter_catalog_audio, "USD 0.0025"),
            label("bytedance-seed/seed-audio-1-0", "0", "0.0025"),
        )
        assertEquals(
            strings.getString(R.string.openrouter_catalog_free),
            label("fish-audio/s2.1-pro-free:free", "0", "0"),
        )
        assertEquals(
            strings.getString(R.string.openrouter_catalog_variable),
            label("example/unknown", "0.000001", "0.00001"),
        )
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
    fun pricingFailureKeepsTheSpeechProfileUsable() = runBlocking {
        val requests = ConcurrentLinkedQueue<Request>()
        val catalog = """
            {"data":[{"id":"mistralai/voxtral-mini-tts-3-0","name":"Voxtral TTS 3","endpoints":[
                {"provider_slug":"mistral/eu","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"type":"enum","values":["voice_3150"]},
                    "response_format":{"type":"enum","values":["pcm","mp3"]}
                }}]}
            ]}]}
        """.trimIndent()
        val json = "application/json".toMediaType()
        val api = OpenRouterApi(
            context,
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                requests.add(request)
                when (request.url.encodedPath) {
                    "/api/v1/audio/speech/models" -> response(request, 200, catalog.toResponseBody(json))
                    "/api/v1/models" -> response(request, 503, "{}".toResponseBody(json))
                    else -> response(request, 404, "{}".toResponseBody(json))
                }
            }.build(),
        )

        val route = api.catalog().single()
        assertEquals("mistralai/voxtral-mini-tts-3-0", route.modelId)
        assertEquals("mistral/eu", route.provider)
        assertEquals("mp3", route.format)
        assertEquals(listOf("voice_3150"), route.voices)
        assertNull(route.price)
        assertEquals(setOf("/api/v1/audio/speech/models", "/api/v1/models"), requests.map { it.url.encodedPath }.toSet())
        assertEquals("speech", requests.single { it.url.encodedPath == "/api/v1/models" }.url.queryParameter("output_modalities"))
        assertTrue(requests.all { it.method == "GET" && it.header("Authorization") == null })
    }

    @Test
    fun catalogUsesThePriceOfEachPinnedProvider() = runBlocking {
        val requests = ConcurrentLinkedQueue<Request>()
        val modelId = "hexgrad/kokoro-82m"
        val modelEndpointsPath = "/api/v1/models/$modelId/endpoints"
        val catalog = """
            {"data":[{"id":"$modelId","endpoints":[
                {"provider_slug":"deepinfra/us","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"values":["if_sara","im_nicola"]},
                    "response_format":{"values":["mp3","pcm"]},
                    "speed":{"type":"range","min":0.25,"max":4}
                }}]},
                {"provider_slug":"together","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"values":["if_sara","im_nicola"]},
                    "response_format":{"values":["mp3","pcm"]}
                }}]},
                {"provider_slug":"unpriced","output_modalities":[{"type":"speech","supported_parameters":{
                    "voice":{"values":["if_sara"]},
                    "response_format":{"values":["mp3"]}
                }}]}
            ]}]}
        """.trimIndent()
        val defaultPrices = """{"data":[{"id":"$modelId","pricing":{"prompt":"0.00000099","completion":"0"}}]}"""
        val endpointPrices = """
            {"data":{"endpoints":[
                {"tag":"together","pricing":{"prompt":"0.000004","completion":"0"}},
                {"tag":"deepinfra/us","pricing":{"prompt":"0.00000099","completion":"0"}}
            ]}}
        """.trimIndent()
        val json = "application/json".toMediaType()
        val api = OpenRouterApi(
            context,
            OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                requests.add(request)
                when (request.url.encodedPath) {
                    "/api/v1/audio/speech/models" -> response(request, 200, catalog.toResponseBody(json))
                    "/api/v1/models" -> response(request, 200, defaultPrices.toResponseBody(json))
                    modelEndpointsPath -> response(request, 200, endpointPrices.toResponseBody(json))
                    else -> response(request, 404, "{}".toResponseBody(json))
                }
            }.build(),
        )

        val routes = api.catalog().associateBy { it.provider }
        val deepInfra = routes.getValue("deepinfra/us")
        val together = routes.getValue("together")
        val strings = localizedContext(context)
        assertEquals(strings.getString(R.string.openrouter_catalog_chars, "USD 0.00099"), deepInfra.priceLabel(strings))
        assertEquals(strings.getString(R.string.openrouter_catalog_chars, "USD 0.004"), together.priceLabel(strings))
        assertNull(routes.getValue("unpriced").priceLabel(strings))
        assertEquals(0.25, checkNotNull(deepInfra.minSpeed), 0.0)
        assertNull(together.minSpeed)
        assertEquals(1, requests.count { it.url.encodedPath == modelEndpointsPath })
    }

    @Test
    fun badSpeechRequestShowsSafeReasonWithoutRetryingOrWritingOutput() = runBlocking {
        val auth = authorization()
        val text = "Private test input echoed by the provider."
        val unknownVoice = JSONObject().put(
            "error",
            JSONObject().put("code", 400).put("message", "Unknown voice. $text ${auth.apiKey}"),
        )
        val nestedRaw = JSONObject().put(
            "error",
            JSONObject().put("message", "The input is too long. $text ${auth.apiKey}"),
        )
        val textTooLong = JSONObject().put(
            "error",
            JSONObject().put("code", 400).put("message", "Provider returned error")
                .put("metadata", JSONObject().put("raw", nestedRaw.toString())),
        )
        val cases = listOf(
            unknownVoice.toString() to R.string.openrouter_rejected_voice,
            textTooLong.toString() to R.string.openrouter_rejected_text_length,
            "Incomplete JSON" to R.string.openrouter_rejected_configuration,
        )
        val strings = localizedContext(context)
        val requestError = strings.getString(R.string.openrouter_speech_bad_request, auth.modelId, auth.selection.route.provider)
        for ((providerError, expectedReason) in cases) {
            val requests = AtomicInteger()
            val api = OpenRouterApi(
                context,
                OkHttpClient.Builder().addInterceptor { chain ->
                    requests.incrementAndGet()
                    response(chain.request(), 400, providerError.toResponseBody("application/json".toMediaType()))
                }.build(),
            )
            val file = tempFile()
            try {
                file.writeText("original output")
                val error = runCatching { api.speech(auth, text, "if_sara", 1f, file) }.exceptionOrNull()
                assertTrue(error is IOException)
                val message = checkNotNull(error?.message)
                assertTrue(message.startsWith(requestError))
                assertTrue(message.contains(strings.getString(expectedReason)))
                assertFalse(message.contains(text))
                assertFalse(message.contains(auth.apiKey))
                assertEquals(1, requests.get())
                assertEquals("original output", file.readText())
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun badKeyRequestDoesNotUseSpeechDiagnostics() = runBlocking {
        val api = OpenRouterApi(
            context,
            OkHttpClient.Builder().addInterceptor { chain ->
                val body = """{"error":{"code":400,"message":"Unknown voice"}}"""
                response(chain.request(), 400, body.toResponseBody("application/json".toMediaType()))
            }.build(),
        )

        val error = runCatching { api.keyStatus("fake-key-for-test") }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(localizedContext(context).getString(R.string.openrouter_request_rejected, 400), error?.message)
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
