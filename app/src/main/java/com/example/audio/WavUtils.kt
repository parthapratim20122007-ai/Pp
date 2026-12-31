package com.example.audio

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class PcmAudio(
    val pcmBytes: ByteArray,
    val sampleRate: Int = 24000,
    val channels: Int = 1,
    val bitsPerSample: Int = 16,
) {
    val durationMs: Long
        get() {
            val bytesPerSecond = sampleRate * channels * (bitsPerSample / 8)
            if (bytesPerSecond <= 0) return 0L
            return (pcmBytes.size.toLong() * 1000L) / bytesPerSecond.toLong()
        }
}

object WavUtils {
    private val RATE_REGEX = Regex("rate=(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * Parses MIME type sample rate (e.g. "audio/L16;codec=pcm;rate=24000").
     */
    fun parseSampleRate(mimeType: String?, defaultRate: Int = 24000): Int {
        if (mimeType.isNullOrBlank()) return defaultRate
        val match = RATE_REGEX.find(mimeType) ?: return defaultRate
        return match.groupValues[1].toIntOrNull()?.takeIf { it in 8000..96000 } ?: defaultRate
    }

    /**
     * Extracts raw PCM samples whether [bytes] already contain a RIFF/WAV header or are raw L16 PCM.
     */
    fun toPcmAudio(bytes: ByteArray, mimeType: String?): PcmAudio {
        if (isWavContainer(bytes)) {
            val parsed = parseWavHeader(bytes)
            if (parsed != null) return parsed
        }
        return PcmAudio(
            pcmBytes = bytes,
            sampleRate = parseSampleRate(mimeType, 24000),
            channels = 1,
            bitsPerSample = 16,
        )
    }

    private fun isWavContainer(bytes: ByteArray): Boolean {
        if (bytes.size < 44) return false
        return bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()
    }

    private fun parseWavHeader(bytes: ByteArray): PcmAudio? {
        if (bytes.size < 44) return null
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var channels = 1
        var sampleRate = 24000
        var bitsPerSample = 16

        while (offset + 8 <= bytes.size) {
            val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
            val chunkSize = buffer.getInt(offset + 4)
            if (chunkSize < 0) return null
            val dataStart = offset + 8
            if (chunkId == "fmt " && chunkSize >= 16 && dataStart + 16 <= bytes.size) {
                channels = buffer.getShort(dataStart + 2).toInt().coerceAtLeast(1)
                sampleRate = buffer.getInt(dataStart + 4).takeIf { it in 8000..96000 } ?: 24000
                bitsPerSample = buffer.getShort(dataStart + 14).toInt().takeIf { it == 8 || it == 16 } ?: 16
            } else if (chunkId == "data") {
                val end = min(bytes.size, dataStart + chunkSize)
                if (end <= dataStart) return null
                return PcmAudio(
                    pcmBytes = bytes.copyOfRange(dataStart, end),
                    sampleRate = sampleRate,
                    channels = channels,
                    bitsPerSample = bitsPerSample,
                )
            }
            // Chunks are word-aligned (padded to even byte boundary)
            val padded = if (chunkSize % 2 == 1) chunkSize + 1 else chunkSize
            offset = dataStart + padded
        }
        return null
    }

    /**
     * Merges multiple PCM chunks into a single valid WAV file with a gentle pause between parts.
     */
    fun mergeChunksToWav(chunks: List<PcmAudio>, pauseMs: Int = 180): ByteArray {
        if (chunks.isEmpty()) return ByteArray(0)
        val first = chunks.first()
        val bytesPerSample = first.bitsPerSample / 8
        val pauseBytesCount = ((first.sampleRate * first.channels * bytesPerSample) * pauseMs) / 1000
        // Keep frame alignment
        val alignedPauseBytes = pauseBytesCount - (pauseBytesCount % (first.channels * bytesPerSample))

        val out = ByteArrayOutputStream()
        chunks.forEachIndexed { index, chunk ->
            out.write(chunk.pcmBytes)
            if (index < chunks.lastIndex && alignedPauseBytes > 0) {
                out.write(ByteArray(alignedPauseBytes))
            }
        }
        val mergedPcm = out.toByteArray()
        return wrapPcmAsWav(mergedPcm, first.sampleRate, first.channels, first.bitsPerSample)
    }

    fun wrapPcmAsWav(
        pcmBytes: ByteArray,
        sampleRate: Int = 24000,
        channels: Int = 1,
        bitsPerSample: Int = 16,
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = channels * bitsPerSample / 8
        val totalDataLen = pcmBytes.size
        val totalSize = 36 + totalDataLen

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII))
        header.putInt(totalSize)
        header.put("WAVE".toByteArray(Charsets.US_ASCII))
        header.put("fmt ".toByteArray(Charsets.US_ASCII))
        header.putInt(16) // PCM chunk size
        header.putShort(1.toShort()) // Linear PCM format
        header.putShort(channels.toShort())
        header.putInt(sampleRate)
        header.putInt(byteRate)
        header.putShort(blockAlign.toShort())
        header.putShort(bitsPerSample.toShort())
        header.put("data".toByteArray(Charsets.US_ASCII))
        header.putInt(totalDataLen)

        val result = ByteArray(44 + totalDataLen)
        System.arraycopy(header.array(), 0, result, 0, 44)
        System.arraycopy(pcmBytes, 0, result, 44, totalDataLen)
        return result
    }

    /**
     * Computes real normalized waveform amplitude bars (0.12f..1.0f) from WAV/PCM bytes.
     */
    fun extractWaveformPeaks(wavOrPcmBytes: ByteArray, barCount: Int = 48): List<Float> {
        if (wavOrPcmBytes.size < 46 || barCount <= 0) return List(barCount) { 0.16f }
        val pcm = toPcmAudio(wavOrPcmBytes, null).pcmBytes
        val sampleCount = pcm.size / 2
        if (sampleCount < barCount) return List(barCount) { 0.18f }

        val buffer = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val bucketSize = max(1, sampleCount / barCount)
        val raw = FloatArray(barCount)
        var maxPeak = 1f

        for (i in 0 until barCount) {
            val start = i * bucketSize
            val end = min(sampleCount, start + bucketSize)
            val step = max(1, (end - start) / 64)
            var sumSq = 0.0
            var count = 0
            var idx = start
            while (idx < end) {
                val sample = abs(buffer.getShort(idx * 2).toInt()).toFloat()
                sumSq += (sample * sample).toDouble()
                count++
                idx += step
            }
            val rms = if (count > 0) kotlin.math.sqrt(sumSq / count).toFloat() else 0f
            raw[i] = rms
            if (rms > maxPeak) maxPeak = rms
        }

        return raw.map { value ->
            (value / maxPeak).coerceIn(0f, 1f) * 0.86f + 0.14f
        }
    }
}
