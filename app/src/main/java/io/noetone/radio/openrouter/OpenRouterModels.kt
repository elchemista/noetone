package io.noetone.radio.openrouter

import android.content.Context
import io.noetone.radio.R
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class OpenRouterSettings(
    val hasKey: Boolean = false,
    val modelId: String? = null,
    val provider: String? = null,
    val narratorVoice: String? = null,
    val hostVoice: String? = null,
    val remainingLimitUsd: String? = null,
    val keyVerified: Boolean = false,
    val catalogPriceLabel: String? = null,
    val recipeKey: String? = null,
) {
    val configured: Boolean
        get() = hasKey && modelId != null && provider != null && narratorVoice != null && hostVoice != null
}

class OpenRouterAuthorization internal constructor(
    internal val apiKey: String,
    internal val selection: OpenRouterSelection,
) {
    val modelId: String get() = selection.route.modelId
    val extension: String get() = selection.route.format
    val recipeKey: String = selection.recipeKey()
}

internal data class OpenRouterSelection(
    val route: OpenRouterRoute,
    val narratorVoice: String,
    val hostVoice: String,
) {
    fun recipeKey(): String {
        val recipe = JSONArray(
            listOf(route.modelId, route.provider, route.format, route.minSpeed, route.maxSpeed, narratorVoice, hostVoice)
        ).toString()
        return "openrouter:" + MessageDigest.getInstance("SHA-256").digest(recipe.toByteArray())
            .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }
}

internal data class OpenRouterRoute(
    val modelId: String,
    val modelName: String,
    val provider: String,
    val providerName: String,
    val format: String,
    val voices: List<String>,
    val minSpeed: Double? = null,
    val maxSpeed: Double? = null,
    val price: OpenRouterPrice? = null,
) {
    val routeId: String get() = "$modelId@$provider"
    val displayName: String get() = "$modelName · $provider"

    fun priceLabel(context: Context): String? = price?.formatLabel(context, modelId)
}

internal data class OpenRouterPrice(val input: BigDecimal, val output: BigDecimal) {
    val isFree: Boolean get() = input.signum() == 0 && output.signum() == 0

    fun formatLabel(context: Context, modelId: String): String = when {
        isFree -> context.getString(R.string.openrouter_catalog_free)
        output.signum() == 0 && modelId.startsWith("fish-audio/") ->
            context.getString(R.string.openrouter_catalog_utf8, input.movePointRight(3).usd())
        output.signum() == 0 ->
            context.getString(R.string.openrouter_catalog_chars, input.movePointRight(3).usd())
        input.signum() == 0 -> context.getString(R.string.openrouter_catalog_audio, output.usd())
        modelId.startsWith("google/gemini-") -> context.getString(
            R.string.openrouter_catalog_text_audio_tokens, input.movePointRight(6).usd(), output.movePointRight(6).usd(),
        )
        else -> context.getString(R.string.openrouter_catalog_variable)
    }
}

internal data class OpenRouterKeyStatus(val remaining: BigDecimal?)

internal fun BigDecimal.usd(): String = "USD " + stripTrailingZeros().toPlainString()

internal fun JSONObject.parseSpeechCatalog(prices: Map<String, OpenRouterPrice>): List<OpenRouterRoute> =
    optJSONArray("data").objects().flatMap { model ->
        val id = model.optString("id")
        if (id.isBlank()) return@flatMap emptyList()
        model.optJSONArray("endpoints").objects().mapNotNull { endpoint ->
            val provider = endpoint.optString("provider_slug")
            val params = endpoint.optJSONArray("output_modalities").objects()
                .firstOrNull { it.optString("type") == "speech" }
                ?.optJSONObject("supported_parameters")
            if (provider.isBlank() || params == null) return@mapNotNull null
            val formats = params.optJSONObject("response_format")?.optJSONArray("values").strings()
            val format = listOf("mp3", "wav").firstOrNull(formats::contains) ?: return@mapNotNull null
            val voices = params.optJSONObject("voice")?.optJSONArray("values").strings()
                .distinct()
                .sortedWith(compareBy<String> { !it.isItalianVoice() }.thenBy { it.lowercase(Locale.ROOT) })
            if (voices.isEmpty()) return@mapNotNull null
            val speed = params.optJSONObject("speed")
            OpenRouterRoute(
                modelId = id,
                modelName = model.optString("name", id),
                provider = provider,
                providerName = endpoint.optString("provider_name", provider),
                format = format,
                voices = voices,
                minSpeed = speed?.optDouble("min")?.takeIf(Double::isFinite),
                maxSpeed = speed?.optDouble("max")?.takeIf(Double::isFinite),
                price = prices[id],
            )
        }
    }.distinctBy { it.routeId }.sortedWith(
        compareBy<OpenRouterRoute> { it.voices.none(String::isItalianVoice) }.thenBy { it.modelName }.thenBy { it.provider }
    )

internal fun JSONObject.parseSpeechPrices(): Map<String, OpenRouterPrice> =
    optJSONArray("data").objects().mapNotNull { model ->
        val id = model.optString("id").takeIf(String::isNotBlank) ?: return@mapNotNull null
        model.readSpeechPrice()?.let { id to it }
    }.toMap()

internal fun JSONObject.parseSpeechEndpointPrices(): Map<String, OpenRouterPrice> =
    optJSONObject("data")?.optJSONArray("endpoints").objects().mapNotNull { endpoint ->
        val tag = endpoint.optString("tag").takeIf(String::isNotBlank) ?: return@mapNotNull null
        endpoint.readSpeechPrice()?.let { tag to it }
    }.toMap()

internal fun JSONObject.speechModelIdsWithMultipleProviders(): Set<String> =
    optJSONArray("data").objects().mapNotNull { model ->
        val providers = model.optJSONArray("endpoints").objects()
            .map { it.optString("provider_slug") }.filter(String::isNotBlank).toSet()
        model.optString("id").takeIf { it.isNotBlank() && providers.size > 1 }
    }.toSet()

private fun JSONObject.readSpeechPrice(): OpenRouterPrice? {
    val pricing = optJSONObject("pricing") ?: return null
    val input = pricing.optString("prompt").toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: return null
    val output = pricing.optString("completion").toBigDecimalOrNull()?.takeIf { it.signum() >= 0 } ?: return null
    return OpenRouterPrice(input, output)
}

private fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { index ->
        (opt(index) as? String)?.takeIf(String::isNotBlank)
    }

private fun String.isItalianVoice(): Boolean {
    val lower = lowercase(Locale.ROOT)
    return lower.startsWith("it_") || lower.startsWith("it-") || lower.endsWith("-it") ||
        lower == "if_sara" || lower == "im_nicola"
}
