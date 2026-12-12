package com.aieditor.app

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.content.Context
import kotlin.math.abs
import kotlin.math.max

/** Lightweight on-device visual scan. It ranks sampled frames by exposure, contrast and change. */
data class AutoEditAnalysis(
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val sampledFrames: Int,
    val explanation: String
)

object AutoEditAnalyzer {
    fun analyze(context: Context, uri: Uri): AutoEditAnalysis {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.takeIf { it > 0 } ?: error("No se pudo leer la duración del video.")
            val stepMs = 2_000L
            val frameScores = mutableListOf<Pair<Long, Double>>()
            var previous = IntArray(96 * 54)
            var hasPrevious = false
            var time = 0L
            while (time < duration && frameScores.size < 240) {
                val bitmap = retriever.getFrameAtTime(time * 1_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                if (bitmap != null) {
                    val scaled = android.graphics.Bitmap.createScaledBitmap(bitmap, 96, 54, true)
                    if (scaled !== bitmap) bitmap.recycle()
                    val pixels = IntArray(96 * 54)
                    scaled.getPixels(pixels, 0, 96, 0, 0, 96, 54)
                    scaled.recycle()
                    var sum = 0.0
                    var sumSquares = 0.0
                    var motion = 0.0
                    for (i in pixels.indices) {
                        val p = pixels[i]
                        val luma = (((p shr 16 and 255) * 0.299) + ((p shr 8 and 255) * 0.587) + ((p and 255) * 0.114))
                        sum += luma
                        sumSquares += luma * luma
                        if (hasPrevious) motion += abs(luma - previous[i])
                        previous[i] = luma.toInt()
                    }
                    val mean = sum / pixels.size
                    val contrast = kotlin.math.sqrt(max(0.0, sumSquares / pixels.size - mean * mean))
                    val motionScore = if (hasPrevious) motion / pixels.size else 0.0
                    // Penalize near-black/near-white frames; reward visible detail and moderate movement.
                    val exposure = (1.0 - abs(mean - 128.0) / 128.0).coerceIn(0.0, 1.0)
                    val score = contrast * 0.55 + motionScore * 0.30 + exposure * 15.0
                    frameScores.add(time to score)
                    hasPrevious = true
                }
                time += stepMs
            }
            require(frameScores.isNotEmpty()) { "No se pudieron analizar fotogramas de este video." }

            // Keep the strongest continuous section, capped at 45 seconds for a quick highlight edit.
            val targetMs = minOf(duration, 45_000L)
            var bestStart = 0L
            var bestScore = Double.NEGATIVE_INFINITY
            val maxStart = (duration - targetMs).coerceAtLeast(0L)
            val starts = frameScores.map { it.first }.filter { it <= maxStart } + maxStart
            for (candidateStart in starts.distinct()) {
                val candidateEnd = candidateStart + targetMs
                val score = frameScores.asSequence()
                    .filter { it.first >= candidateStart && it.first < candidateEnd }
                    .sumOf { it.second }
                if (score > bestScore) {
                    bestScore = score
                    bestStart = candidateStart
                }
            }
            val end = minOf(duration, bestStart + targetMs)
            return AutoEditAnalysis(
                startMs = bestStart,
                endMs = end,
                durationMs = duration,
                sampledFrames = frameScores.size,
                explanation = if (duration > targetMs) "Se eligió el tramo continuo con mejor puntuación visual (contraste, iluminación y cambios entre fotogramas)." else "Se revisó el video completo; su duración permite conservarlo entero."
            )
        } finally {
            retriever.release()
        }
    }
}
