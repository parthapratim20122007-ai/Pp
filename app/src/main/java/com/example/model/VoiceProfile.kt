package com.example.model

enum class VoiceEngineMode(
    val id: String,
    val label: String,
    val subtitle: String,
) {
    UNLIMITED_FREE(
        id = "unlimited_free",
        label = "Unlimited Free",
        subtitle = "Instant on-device Hinglish • Zero quota • Offline",
    ),
    STUDIO_AI(
        id = "studio_ai",
        label = "Studio HD (AI)",
        subtitle = "Gemini studio male voice • Billing/quota applies",
    );

    companion object {
        fun fromId(id: String?): VoiceEngineMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: UNLIMITED_FREE
    }
}

enum class VoiceProfile(
    val id: String,
    val apiVoiceName: String,
    val displayName: String,
    val subtitle: String,
    val description: String,
    val tag: String,
) {
    ORUS(
        id = "orus",
        apiVoiceName = "Orus",
        displayName = "Orus",
        subtitle = "Balanced & Clear",
        description = "Crisp, natural Hinglish male narration. Long chat explanations aur study notes ke liye best.",
        tag = "Default"
    ),
    CHARON(
        id = "charon",
        apiVoiceName = "Charon",
        displayName = "Charon",
        subtitle = "Deep & Calm",
        description = "Warm, grounded baritone awaaz. Shaant reading aur late-night listening ke liye ideal.",
        tag = "Baritone"
    ),
    PUCK(
        id = "puck",
        apiVoiceName = "Puck",
        displayName = "Puck",
        subtitle = "Friendly & Natural",
        description = "Conversational, dost-jaisi smooth awaaz. Casual messages aur guides read karne ke liye.",
        tag = "Conversational"
    ),
    FENRIR(
        id = "fenrir",
        apiVoiceName = "Fenrir",
        displayName = "Fenrir",
        subtitle = "Strong & Crisp",
        description = "Clear projection aur confident tone. Tech summaries aur important points ke liye.",
        tag = "Studio"
    );

    companion object {
        fun fromId(id: String?): VoiceProfile =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: ORUS
    }
}

enum class DeliveryStyle(
    val id: String,
    val label: String,
    val instruction: String,
) {
    NATURAL(
        id = "natural",
        label = "Natural",
        instruction = "relaxed, natural, everyday conversational Indian Hinglish pacing"
    ),
    CALM(
        id = "calm",
        label = "Calm",
        instruction = "slow, steady, calm and soothing clear diction"
    ),
    CRISP(
        id = "crisp",
        label = "Crisp",
        instruction = "clean, sharp, articulate podcast-studio narration"
    ),
    ENERGETIC(
        id = "energetic",
        label = "Energetic",
        instruction = "warm, engaging, upbeat and lively clear delivery"
    );

    companion object {
        fun fromId(id: String?): DeliveryStyle =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: NATURAL
    }
}

object PlaybackSpeeds {
    val options: List<Float> = listOf(0.75f, 1.0f, 1.15f, 1.25f, 1.5f, 1.75f, 2.0f)

    fun format(speed: Float): String {
        return if (speed == speed.toInt().toFloat()) {
            "${speed.toInt()}.0x"
        } else {
            val formatted = String.format(java.util.Locale.US, "%.2f", speed).trimEnd('0')
            "${formatted}x"
        }
    }
}

object TextUtils {
    private val WHITESPACE_REGEX = Regex("\\s+")
    private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?।\\n])\\s+")
    private val MARKDOWN_SYMBOLS_REGEX = Regex("(\\*\\*|__|~~|`)")

    fun countWords(text: String): Int {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return 0
        return trimmed.split(WHITESPACE_REGEX).count { it.isNotBlank() }
    }

    fun estimateDurationSeconds(text: String): Int {
        val words = countWords(text)
        if (words == 0) return 0
        // Average conversational Hinglish narration ~140 words/minute
        return kotlin.math.max(1, kotlin.math.round(words / 2.33).toInt())
    }

    fun deriveTitle(text: String): String {
        val cleaned = text.trim()
            .lineSequence()
            .firstOrNull { it.isNotBlank() }
            .orEmpty()
            .replace(Regex("^#+\\s*"), "")
            .replace(MARKDOWN_SYMBOLS_REGEX, "")
            .trim()
        return if (cleaned.length > 52) {
            cleaned.take(52).substringBeforeLast(' ').ifBlank { cleaned.take(52) } + "…"
        } else {
            cleaned.ifBlank { "Saved Clip" }
        }
    }

    /**
     * Removes only invisible formatting tokens like ** or backticks so TTS reads
     * cleanly without saying "asterisk asterisk", while keeping every actual word untouched.
     */
    fun prepareForSpeech(rawChunk: String): String {
        return rawChunk
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s+"), "")
            .replace(Regex("(?m)^\\s*[-*•]\\s+"), "")
            .replace(MARKDOWN_SYMBOLS_REGEX, "")
            .trim()
    }

    /**
     * Splits long chat text into natural paragraph/sentence chunks under [maxChars]
     * for responsive playback and zero model output truncation.
     */
    fun splitIntoChunks(rawText: String, maxChars: Int = 750): List<String> {
        val normalized = rawText.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        if (normalized.length <= maxChars) return listOf(normalized)

        val paragraphs = normalized.split(Regex("\n{2,}"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val result = mutableListOf<String>()
        val current = StringBuilder()

        fun flush() {
            val chunk = current.toString().trim()
            if (chunk.isNotEmpty()) {
                result.add(chunk)
            }
            current.clear()
        }

        for (para in paragraphs) {
            if (para.length <= maxChars) {
                if (current.isEmpty()) {
                    current.append(para)
                } else if (current.length + 2 + para.length <= maxChars) {
                    current.append("\n\n").append(para)
                } else {
                    flush()
                    current.append(para)
                }
            } else {
                val sentences = para.split(SENTENCE_SPLIT_REGEX)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }

                for (sentence in sentences) {
                    if (sentence.length <= maxChars) {
                        if (current.isEmpty()) {
                            current.append(sentence)
                        } else if (current.length + 1 + sentence.length <= maxChars) {
                            current.append(' ').append(sentence)
                        } else {
                            flush()
                            current.append(sentence)
                        }
                    } else {
                        // Last-resort word-boundary split for very long run-on sentences
                        flush()
                        var start = 0
                        while (start < sentence.length) {
                            var end = (start + maxChars).coerceAtMost(sentence.length)
                            if (end < sentence.length) {
                                val spaceIdx = sentence.lastIndexOf(' ', end)
                                if (spaceIdx > start + maxChars / 2) {
                                    end = spaceIdx
                                }
                            }
                            result.add(sentence.substring(start, end).trim())
                            start = end
                            while (start < sentence.length && sentence[start].isWhitespace()) start++
                        }
                    }
                }
            }
        }
        flush()
        return result.filter { it.isNotBlank() }
    }

    /**
     * Splits text with a smaller opening chunk (~260 chars) so playback starts ASAP,
     * followed by larger chunks (~620 chars) for smooth, low-overhead synthesis.
     */
    fun splitIntoProgressiveChunks(
        rawText: String,
        firstChunkMax: Int = 260,
        restChunkMax: Int = 620,
    ): List<String> {
        val normalized = rawText.replace("\r\n", "\n").trim()
        if (normalized.isEmpty()) return emptyList()
        if (normalized.length <= firstChunkMax) return listOf(normalized)

        val sentences = normalized
            .split(SENTENCE_SPLIT_REGEX)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.isEmpty()) return splitIntoChunks(normalized, restChunkMax)

        val firstBuilder = StringBuilder()
        var index = 0
        while (index < sentences.size) {
            val s = sentences[index]
            if (firstBuilder.isEmpty()) {
                if (s.length <= firstChunkMax + 80) {
                    firstBuilder.append(s)
                    index++
                } else {
                    // Very long first sentence -> split cleanly at comma/word boundary
                    val cut = findNaturalBreak(s, firstChunkMax)
                    val firstPart = s.substring(0, cut).trim()
                    val remainder = s.substring(cut).trim()
                    val restList = buildList {
                        if (remainder.isNotEmpty()) add(remainder)
                        for (i in index + 1 until sentences.size) add(sentences[i])
                    }.joinToString(" ")
                    val tailChunks = if (restList.isNotBlank()) splitIntoChunks(restList, restChunkMax) else emptyList()
                    return listOf(firstPart) + tailChunks
                }
            } else if (firstBuilder.length + 1 + s.length <= firstChunkMax) {
                firstBuilder.append(' ').append(s)
                index++
            } else {
                break
            }
        }

        val first = firstBuilder.toString().trim()
        val remainingText = sentences.drop(index).joinToString(" ").trim()
        val rest = if (remainingText.isNotEmpty()) splitIntoChunks(remainingText, restChunkMax) else emptyList()
        return listOf(first) + rest
    }

    private fun findNaturalBreak(text: String, maxChars: Int): Int {
        val safeMax = maxChars.coerceAtMost(text.length)
        val commaIdx = text.lastIndexOf(',', safeMax)
        if (commaIdx > safeMax / 2) return commaIdx + 1
        val semicolonIdx = text.lastIndexOf(';', safeMax)
        if (semicolonIdx > safeMax / 2) return semicolonIdx + 1
        val spaceIdx = text.lastIndexOf(' ', safeMax)
        if (spaceIdx > safeMax / 3) return spaceIdx
        return safeMax
    }

    fun formatDurationMs(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(java.util.Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(java.util.Locale.US, "%02d:%02d", minutes, seconds)
        }
    }
}
