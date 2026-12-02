package io.noetone.radio.speech

import java.util.IllformedLocaleException
import java.util.Locale

enum class SpeechLanguage(
    val tag: String,
    val narratorVoiceId: String,
    val hostVoiceId: String,
    val narratorName: String,
    val hostName: String,
) {
    ITALIAN("it", "if_sara", "im_nicola", "Sara", "Nicola"),
    ENGLISH("en", "af_heart", "am_adam", "Heart", "Adam");

    val voiceIds = setOf(narratorVoiceId, hostVoiceId)

    fun voiceName(voiceId: String): String? = when (voiceId) {
        narratorVoiceId -> narratorName
        hostVoiceId -> hostName
        else -> null
    }

    companion object {
        fun fromTag(tag: String): SpeechLanguage? {
            val language = try {
                Locale.Builder().setLanguageTag(tag).build().language
            } catch (_: IllformedLocaleException) {
                return null
            }
            return entries.firstOrNull { it.tag == language }
        }

        fun fromVoiceId(voiceId: String): SpeechLanguage? =
            entries.firstOrNull { voiceId in it.voiceIds }
    }
}
