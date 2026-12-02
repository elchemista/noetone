package io.noetone.radio.data

import java.text.BreakIterator
import java.util.Locale

internal object EditorialSegmenter {
    private val whitespace = Regex("[\\p{Z}\\s]+")

    fun split(text: String, wordsPerSegment: Int = 160, locale: Locale = Locale.ITALIAN): List<String> {
        require(wordsPerSegment > 0)
        val source = text.trim()
        if (source.isEmpty()) return emptyList()

        val boundaries = BreakIterator.getSentenceInstance(locale)
        boundaries.setText(source)
        val segments = mutableListOf<String>()
        val pending = ArrayList<String>(wordsPerSegment)

        fun flush() {
            if (pending.isNotEmpty()) {
                segments.add(pending.joinToString(" "))
                pending.clear()
            }
        }

        var start = boundaries.first()
        var end = boundaries.next()
        while (end != BreakIterator.DONE) {
            val words = source.substring(start, end).trim().split(whitespace)
                .filter(String::isNotEmpty)
            if (pending.size + words.size > wordsPerSegment) flush()
            for (word in words) {
                if (pending.size == wordsPerSegment) flush()
                pending.add(word)
            }
            start = end
            end = boundaries.next()
        }

        flush()
        return segments
    }
}
