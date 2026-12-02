package io.noetone.radio.data

import android.util.JsonReader
import android.util.JsonToken
import io.noetone.radio.speech.KokoroSpeechEngine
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
    val tags: String?,
    val sources: String?,
    val narratorVoice: String?,
    val hostVoice: String?,
    val chapters: List<EditorialChapter>,
    val transitions: List<EditorialTransition>,
) {
    companion object {
        fun parse(source: String): EditorialPackage {
            val root = parseObject(source)
            require(root.optionalInteger("schema_version") == 1) { "La versione del pacchetto deve essere 1." }
            val locale = Locale.forLanguageTag(root.requiredText("language", "pacchetto"))
            require(locale.language == "it") { "Questo motore accetta pacchetti in italiano." }
            val episode = root.opt("episode") as? JSONObject
                ?: throw IllegalArgumentException("Manca l'oggetto episode.")
            val chapters = root.objects("chapters").map(EditorialChapter::parse)
            val transitions = root.objects("transitions", optional = true).map(EditorialTransition::parse)
            chapters.requireUnique(EditorialChapter::id, "Gli ID dei capitoli devono essere univoci.")
            chapters.mapNotNull(EditorialChapter::order).requireUnique({ it }, "L'ordine dei capitoli deve essere univoco.")
            transitions.requireUnique(EditorialTransition::id, "Gli ID dei raccordi devono essere univoci.")
            val sourceList = root.objects("sources", optional = true)
            return EditorialPackage(
                id = episode.requiredId("id", "episode"),
                title = episode.requiredText("title", "episode"),
                description = episode.optionalText("description"),
                languageTag = locale.toLanguageTag(),
                tags = episode.optionalTags(),
                sources = sourceList.takeIf(List<JSONObject>::isNotEmpty)?.let { JSONArray(it).toString() },
                narratorVoice = episode.optionalVoice("narrator_voice"),
                hostVoice = episode.optionalVoice("host_voice"),
                chapters = chapters,
                transitions = transitions,
            )
        }

        private fun parseObject(source: String): JSONObject {
            val document = source.trim().removePrefix("\uFEFF")
            try {
                JsonReader(StringReader(document)).use { reader ->
                    require(reader.peek() == JsonToken.BEGIN_OBJECT) {
                        "Il pacchetto deve contenere un oggetto JSON."
                    }
                    reader.readBoundedValue()
                    require(reader.peek() == JsonToken.END_DOCUMENT) {
                        "Il pacchetto deve contenere un solo oggetto JSON."
                    }
                }
                return JSONObject(document)
            } catch (error: IOException) {
                throw IllegalArgumentException("Il pacchetto JSON non è valido.", error)
            } catch (error: JSONException) {
                throw IllegalArgumentException("Il pacchetto JSON non è valido.", error)
            }
        }
    }
}

private fun JsonReader.readBoundedValue(depth: Int = 0) {
    require(depth < 64) { "Il pacchetto contiene troppi livelli di oggetti annidati." }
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
) {
    companion object {
        fun parse(row: JSONObject): EditorialChapter {
            val id = row.requiredId("id", "capitolo")
            val segments = row.objects("segments").map { EditorialSegment.parse(it, id) }
            segments.requireUnique(EditorialSegment::id, "ID dei segmenti duplicati nel capitolo «$id».")
            segments.requireUnique(EditorialSegment::order, "Ordine dei segmenti duplicato nel capitolo «$id».")
            return EditorialChapter(
                id = id,
                order = row.optionalInteger("order")?.also {
                    require(it >= 0) { "L'ordine del capitolo «$id» non è valido." }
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
    }
}

internal data class EditorialSegment(
    val id: String,
    val order: Int,
    val text: String,
    val speed: Float?,
    val pauseAfterMs: Int?,
) {
    companion object {
        fun parse(row: JSONObject, chapterId: String): EditorialSegment {
            val id = row.requiredId("id", chapterId)
            val order = row.optionalInteger("order")
            require(order != null && order >= 0) { "L'ordine del segmento «$id» non è valido." }
            val speed = row.optionalNumber("speed")?.toFloat()
            require(speed == null || speed in 0.5f..2f) { "La velocità del segmento «$id» deve essere tra 0,5 e 2." }
            val pause = row.optionalInteger("pause_after_ms")
            require(pause == null || pause in 0..5_000) { "La pausa del segmento «$id» deve essere tra 0 e 5000 ms." }
            return EditorialSegment(id, order, row.requiredText("text", id), speed, pause)
        }
    }
}

internal data class EditorialTransition(
    val id: String,
    val from: String?,
    val to: String?,
    val text: String,
) {
    companion object {
        fun parse(row: JSONObject): EditorialTransition {
            val id = row.requiredId("id", "raccordo")
            require(row.optionalText("role") == "host") { "Il raccordo «$id» deve usare il ruolo host." }
            val from = row.optionalId("from")
            val to = row.optionalId("to")
            require(from == null || (to != null && from != to)) { "Controlla i capitoli collegati dal raccordo «$id»." }
            return EditorialTransition(id, from, to, row.requiredText("text", id))
        }
    }
}

private fun JSONObject.requiredText(key: String, subject: String): String =
    optionalText(key)?.takeIf(String::isNotBlank)
        ?: throw IllegalArgumentException("Il campo «$key» manca in «$subject».")

private fun JSONObject.optionalText(key: String): String? = optionalValue(key)?.let {
    require(it is String) { "Il campo «$key» deve essere testo." }
    it.trim()
}

private fun JSONObject.requiredId(key: String, subject: String): String =
    optionalId(key) ?: throw IllegalArgumentException("Manca l'ID «$key» in «$subject».")

private fun JSONObject.optionalId(key: String): String? = optionalText(key)?.also {
    require(it.isNotBlank() && it.length <= 160) { "L'ID «$key» deve contenere da 1 a 160 caratteri." }
}

private fun JSONObject.optionalVoice(key: String): String? = optionalText(key)?.also {
    require(it == KokoroSpeechEngine.DEFAULT_VOICE_ID || it == KokoroSpeechEngine.HOST_VOICE_ID) {
        "La voce «$it» non è disponibile. Scegli Sara (if_sara) o Nicola (im_nicola)."
    }
}

private fun JSONObject.optionalTags(): String? = optionalArray("tags")?.let { values ->
    val tags = (0 until values.length()).map { index ->
        val tag = values.opt(index)
        require(tag is String && tag.isNotBlank()) { "Ogni tag deve essere un testo non vuoto." }
        tag.trim()
    }
    JSONArray(tags.distinct()).toString()
}

private fun JSONObject.optionalArray(key: String): JSONArray? = optionalValue(key)?.let {
    require(it is JSONArray) { "Il campo «$key» deve essere un elenco." }
    it
}

private fun JSONObject.objects(key: String, optional: Boolean = false): List<JSONObject> {
    val values = optionalArray(key)
    if (values == null && optional) return emptyList()
    require(values != null) { "Manca l'elenco «$key»." }
    return (0 until values.length()).map { index ->
        values.opt(index) as? JSONObject
            ?: throw IllegalArgumentException("L'elemento ${index + 1} di «$key» deve essere un oggetto.")
    }
}

private fun JSONObject.optionalBoolean(key: String): Boolean? = optionalValue(key)?.let {
    require(it is Boolean) { "Il campo «$key» deve essere un valore booleano." }
    it
}

private fun JSONObject.optionalNumber(key: String): Double? = optionalValue(key)?.let {
    require(it is Number && it.toDouble().isFinite()) { "Il campo «$key» deve essere un numero." }
    it.toDouble()
}

private fun JSONObject.optionalInteger(key: String): Int? = optionalNumber(key)?.let {
    val integer = it.toInt()
    require(it == integer.toDouble()) { "Il campo «$key» deve essere un numero intero." }
    integer
}

private fun JSONObject.optionalRating(key: String): Int? = optionalInteger(key)?.also {
    require(it in 1..5) { "Il campo «$key» deve essere compreso tra 1 e 5." }
}

private fun JSONObject.optionalValue(key: String): Any? = opt(key)?.takeUnless { it == JSONObject.NULL }

private fun <T, K> List<T>.requireUnique(key: (T) -> K, error: String) {
    require(map(key).toSet().size == size) { error }
}
