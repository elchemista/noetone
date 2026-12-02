package io.noetone.radio.data

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import androidx.annotation.StringRes
import io.noetone.radio.R
import io.noetone.radio.speech.SpeechLanguage
import java.io.IOException
import java.io.StringReader
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class ImportConflictException(message: String) : IllegalArgumentException(message)

internal data class EditorialPackage(
    val id: String,
    val title: String,
    val description: String?,
    val languageTag: String,
    val speechLanguage: SpeechLanguage,
    val tags: String?,
    val sources: String?,
    val narratorVoice: String?,
    val hostVoice: String?,
    val chapters: List<EditorialChapter>,
    val transitions: List<EditorialTransition>,
)

internal data class EditorialChapter(
    val id: String,
    val order: Int?,
    val title: String,
    val summary: String?,
    val tags: String?,
    val complexity: Int?,
    val calmness: Int?,
    val radioEligible: Boolean?,
    val segments: List<EditorialSegment>,
)

internal data class EditorialSegment(
    val id: String,
    val order: Int,
    val text: String,
    val speed: Float?,
    val pauseAfterMs: Int?,
)

internal data class EditorialTransition(
    val id: String,
    val from: String?,
    val to: String?,
    val text: String,
)

internal class EditorialPackageParser(private val context: Context) {
    fun parse(source: String): EditorialPackage {
        val root = parseObject(source)
        require(root.optionalInteger("schema_version") == 1) { context.getString(R.string.editorial_version) }
        val tag = root.requiredText("language", context.getString(R.string.editorial_subject_package))
        val language = SpeechLanguage.fromTag(tag)
            ?: throw IllegalArgumentException(context.getString(R.string.editorial_supported_languages))
        val episode = root.opt("episode") as? JSONObject
            ?: throw IllegalArgumentException(context.getString(R.string.editorial_missing_episode))
        val chapters = root.objects("chapters").map(::parseChapter)
        val transitions = root.objects("transitions", optional = true).map(::parseTransition)
        chapters.requireUnique(EditorialChapter::id, R.string.editorial_chapter_ids_unique)
        chapters.mapNotNull(EditorialChapter::order).requireUnique({ it }, R.string.editorial_chapter_order_unique)
        transitions.requireUnique(EditorialTransition::id, R.string.editorial_transition_ids_unique)
        val sources = root.objects("sources", optional = true)
        return EditorialPackage(
            id = episode.requiredId("id", "episode"),
            title = episode.requiredText("title", "episode"),
            description = episode.optionalText("description"),
            languageTag = Locale.forLanguageTag(tag).toLanguageTag(),
            speechLanguage = language,
            tags = episode.optionalTags(),
            sources = sources.takeIf(List<JSONObject>::isNotEmpty)?.let { JSONArray(it).toString() },
            narratorVoice = episode.optionalVoice("narrator_voice", language),
            hostVoice = episode.optionalVoice("host_voice", language),
            chapters = chapters,
            transitions = transitions,
        )
    }

    private fun parseChapter(row: JSONObject): EditorialChapter {
        val id = row.requiredId("id", context.getString(R.string.editorial_subject_chapter))
        val segments = row.objects("segments").map { parseSegment(it, id) }
        segments.requireUnique(EditorialSegment::id, R.string.editorial_segment_ids_unique, id)
        segments.requireUnique(EditorialSegment::order, R.string.editorial_segment_order_unique, id)
        return EditorialChapter(
            id = id,
            order = row.optionalInteger("order")?.also {
                require(it >= 0) { context.getString(R.string.editorial_invalid_chapter_order, id) }
            },
            title = row.requiredText("title", id),
            summary = row.optionalText("summary"),
            tags = row.optionalTags(),
            complexity = row.optionalRating("complexity"),
            calmness = row.optionalRating("calmness"),
            radioEligible = row.optionalBoolean("radio_eligible"),
            segments = segments,
        )
    }

    private fun parseSegment(row: JSONObject, chapterId: String): EditorialSegment {
        val id = row.requiredId("id", chapterId)
        val order = row.optionalInteger("order")
        require(order != null && order >= 0) { context.getString(R.string.editorial_invalid_segment_order, id) }
        val speed = row.optionalNumber("speed")?.toFloat()
        require(speed == null || speed in 0.5f..2f) { context.getString(R.string.editorial_invalid_segment_speed, id) }
        val pause = row.optionalInteger("pause_after_ms")
        require(pause == null || pause in 0..5_000) { context.getString(R.string.editorial_invalid_segment_pause, id) }
        return EditorialSegment(id, order, row.requiredText("text", id), speed, pause)
    }

    private fun parseTransition(row: JSONObject): EditorialTransition {
        val id = row.requiredId("id", context.getString(R.string.editorial_subject_transition))
        require(row.optionalText("role") == "host") { context.getString(R.string.editorial_invalid_transition_role, id) }
        val from = row.optionalId("from")
        val to = row.optionalId("to")
        require(from == null || (to != null && from != to)) {
            context.getString(R.string.editorial_invalid_transition_target, id)
        }
        return EditorialTransition(id, from, to, row.requiredText("text", id))
    }

    private fun parseObject(source: String): JSONObject {
        val document = source.trim().removePrefix("\uFEFF")
        try {
            JsonReader(StringReader(document)).use { reader ->
                require(reader.peek() == JsonToken.BEGIN_OBJECT) {
                    context.getString(R.string.editorial_json_object)
                }
                reader.readBoundedValue()
                require(reader.peek() == JsonToken.END_DOCUMENT) {
                    context.getString(R.string.editorial_json_single_object)
                }
            }
            return JSONObject(document)
        } catch (error: IOException) {
            throw IllegalArgumentException(context.getString(R.string.editorial_json_invalid), error)
        } catch (error: JSONException) {
            throw IllegalArgumentException(context.getString(R.string.editorial_json_invalid), error)
        }
    }

    private fun JsonReader.readBoundedValue(depth: Int = 0) {
        require(depth < 64) { context.getString(R.string.editorial_json_depth) }
        when (peek()) {
            JsonToken.BEGIN_OBJECT -> {
                beginObject()
                while (hasNext()) {
                    nextName()
                    readBoundedValue(depth + 1)
                }
                endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                beginArray()
                while (hasNext()) readBoundedValue(depth + 1)
                endArray()
            }
            else -> skipValue()
        }
    }

    private fun JSONObject.requiredText(key: String, subject: String): String =
        optionalText(key)?.takeIf(String::isNotBlank)
            ?: throw IllegalArgumentException(context.getString(R.string.editorial_field_missing, key, subject))

    private fun JSONObject.optionalText(key: String): String? = optionalValue(key)?.let {
        require(it is String) { context.getString(R.string.editorial_field_text, key) }
        it.trim()
    }

    private fun JSONObject.requiredId(key: String, subject: String): String =
        optionalId(key) ?: throw IllegalArgumentException(context.getString(R.string.editorial_id_missing, key, subject))

    private fun JSONObject.optionalId(key: String): String? = optionalText(key)?.also {
        require(it.isNotBlank() && it.length <= 160) { context.getString(R.string.editorial_invalid_id, key) }
    }

    private fun JSONObject.optionalVoice(key: String, language: SpeechLanguage): String? = optionalText(key)?.also {
        require(it in language.voiceIds) {
            context.getString(
                R.string.editorial_incompatible_voice, it, language.tag, language.narratorVoiceId, language.hostVoiceId,
            )
        }
    }

    private fun JSONObject.optionalTags(): String? = optionalArray("tags")?.let { values ->
        val tags = (0 until values.length()).map { index ->
            val tag = values.opt(index)
            require(tag is String && tag.isNotBlank()) { context.getString(R.string.editorial_nonempty_tag) }
            tag.trim()
        }
        JSONArray(tags.distinct()).toString()
    }

    private fun JSONObject.optionalArray(key: String): JSONArray? = optionalValue(key)?.let {
        require(it is JSONArray) { context.getString(R.string.editorial_field_list, key) }
        it
    }

    private fun JSONObject.objects(key: String, optional: Boolean = false): List<JSONObject> {
        val values = optionalArray(key)
        if (values == null && optional) return emptyList()
        require(values != null) { context.getString(R.string.editorial_list_missing, key) }
        return (0 until values.length()).map { index ->
            values.opt(index) as? JSONObject
                ?: throw IllegalArgumentException(context.getString(R.string.editorial_list_object, index + 1, key))
        }
    }

    private fun JSONObject.optionalBoolean(key: String): Boolean? = optionalValue(key)?.let {
        require(it is Boolean) { context.getString(R.string.editorial_field_boolean, key) }
        it
    }

    private fun JSONObject.optionalNumber(key: String): Double? = optionalValue(key)?.let {
        require(it is Number && it.toDouble().isFinite()) { context.getString(R.string.editorial_field_number, key) }
        it.toDouble()
    }

    private fun JSONObject.optionalInteger(key: String): Int? = optionalNumber(key)?.let {
        val integer = it.toInt()
        require(it == integer.toDouble()) { context.getString(R.string.editorial_field_integer, key) }
        integer
    }

    private fun JSONObject.optionalRating(key: String): Int? = optionalInteger(key)?.also {
        require(it in 1..5) { context.getString(R.string.editorial_field_rating, key) }
    }

    private fun JSONObject.optionalValue(key: String): Any? = opt(key)?.takeUnless { it == JSONObject.NULL }

    private fun <T, K> List<T>.requireUnique(key: (T) -> K, @StringRes message: Int, vararg args: Any) {
        require(map(key).toSet().size == size) { context.getString(message, *args) }
    }
}
