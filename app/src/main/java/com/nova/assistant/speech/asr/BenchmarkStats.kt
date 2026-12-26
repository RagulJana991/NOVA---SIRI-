package com.nova.assistant.speech.asr

import androidx.compose.runtime.Immutable
import java.util.Locale

@Immutable
data class StageTimingsMs(
    val melMs: Double = 0.0,
    val encodeMs: Double = 0.0,
    val decodeMs: Double = 0.0,
    val batchdMs: Double = 0.0,
    val promptMs: Double = 0.0,
    val sampleMs: Double = 0.0,
    val extractMs: Double = 0.0
)

@Immutable
data class BenchmarkTrialSample(
    val threadCount: Int,
    val iterationIndex: Int,
    val isWarmup: Boolean,
    val audioDurationMs: Long,
    val preprocessMs: Long,
    val inferenceMs: Long,
    val endToTextMs: Long,
    val stages: StageTimingsMs,
    val inferenceCpuPercent: Double?,
    val pssKb: Long?,
    val rssKb: Long?,
    val swapKb: Long?,
    val nativeHeapAllocBytes: Long?,
    val outputDigestHex: String
)

@Immutable
data class ThreadConfigSummary(
    val threadCount: Int,
    val measuredRuns: Int,
    val meanInferenceMs: Double,
    val medianInferenceMs: Double,
    val p95InferenceMs: Double?,
    val minInferenceMs: Long,
    val maxInferenceMs: Long,
    val avgEndToTextMs: Double,
    val avgRtf: Double?,
    val meanMelMs: Double,
    val meanEncodeMs: Double,
    val meanDecodeMs: Double,
    val meanBatchdMs: Double,
    val meanPromptMs: Double,
    val meanSampleMs: Double,
    val meanExtractMs: Double,
    val avgCpuPercent: Double?,
    val peakCpuPercent: Double?,
    val peakPssKb: Long?,
    val peakRssKb: Long?,
    val maxSwapKb: Long?,
    val speedupVs1T: Double?,
    val efficiencyPercent: Double?,
    val latencyReductionVs4TPct: Double?,
    val uniqueOutputCount: Int
)

@Immutable
data class WerResult(
    val referenceWords: Int,
    val substitutions: Int,
    val deletions: Int,
    val insertions: Int,
    val werPercent: Double
)

/**
 * Pure Kotlin parallel-computing statistics, configuration rotation, and WER utilities.
 */
object BenchmarkStats {

    val SCREENING_THREAD_CONFIGS: List<Int> = listOf(1, 2, 4, 6, 8)
    val REFERENCE_SENTENCES: List<Pair<String, String>> = listOf(
        "ref_gpu" to "Explain the working of a GPU.",
        "ref_greeting" to "Hello Nova, my name is Ragul.",
        "ref_sms" to "Send a message to Kiran that I will reach home at six."
    )

    fun isAllowedThreadConfig(threads: Int): Boolean = threads in SCREENING_THREAD_CONFIGS

    /**
     * Rotates configuration order per round to cancel thermal drift bias.
     */
    fun rotateOrder(configs: List<Int>, roundIndex: Int): List<Int> {
        if (configs.isEmpty()) return emptyList()
        val shift = ((roundIndex % configs.size) + configs.size) % configs.size
        return configs.drop(shift) + configs.take(shift)
    }

    fun excludeWarmups(samples: List<BenchmarkTrialSample>): List<BenchmarkTrialSample> =
        samples.filterNot { it.isWarmup }

    fun computeMedian(values: List<Double>): Double {
        require(values.isNotEmpty()) { "Cannot compute median of empty list" }
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[mid]
        } else {
            (sorted[mid - 1] + sorted[mid]) / 2.0
        }
    }

    /**
     * Nearest-rank P95. Returns null when fewer than [minSamplesForP95] observations exist.
     */
    fun computeP95(values: List<Double>, minSamplesForP95: Int = 5): Double? {
        if (values.size < minSamplesForP95) return null
        val sorted = values.sorted()
        val rank = kotlin.math.ceil(0.95 * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }

    fun computeSpeedup(singleThreadMedianMs: Double?, nThreadMedianMs: Double?): Double? {
        if (singleThreadMedianMs == null || nThreadMedianMs == null ||
            singleThreadMedianMs <= 0.0 || nThreadMedianMs <= 0.0
        ) {
            return null
        }
        return singleThreadMedianMs / nThreadMedianMs
    }

    fun computeParallelEfficiencyPercent(speedup: Double?, threadCount: Int): Double? {
        if (speedup == null || threadCount <= 0) return null
        return (speedup / threadCount.toDouble()) * 100.0
    }

    fun computeLatencyReductionPct(baseline4TMedianMs: Double?, candidateMedianMs: Double?): Double? {
        if (baseline4TMedianMs == null || candidateMedianMs == null || baseline4TMedianMs <= 0.0) {
            return null
        }
        return ((baseline4TMedianMs - candidateMedianMs) / baseline4TMedianMs) * 100.0
    }

    fun summarizeByThreadCount(allSamples: List<BenchmarkTrialSample>): List<ThreadConfigSummary> {
        val measured = excludeWarmups(allSamples)
        val grouped = measured.groupBy { it.threadCount }.toSortedMap()

        val medians = grouped.mapValues { (_, list) ->
            computeMedian(list.map { it.inferenceMs.toDouble() })
        }
        val t1Median = medians[1]
        val t4Median = medians[4]

        return grouped.map { (threads, list) ->
            val infDoubles = list.map { it.inferenceMs.toDouble() }
            val medianInf = medians.getValue(threads)
            val speedup = computeSpeedup(t1Median, medianInf)
            val eff = computeParallelEfficiencyPercent(speedup, threads)
            val redVs4 = computeLatencyReductionPct(t4Median, medianInf)
            val rtfs = list.mapNotNull { TranscriptionMetrics.computeRtf(it.inferenceMs, it.audioDurationMs) }
            val cpus = list.mapNotNull { it.inferenceCpuPercent }

            ThreadConfigSummary(
                threadCount = threads,
                measuredRuns = list.size,
                meanInferenceMs = infDoubles.average(),
                medianInferenceMs = medianInf,
                p95InferenceMs = computeP95(infDoubles),
                minInferenceMs = list.minOf { it.inferenceMs },
                maxInferenceMs = list.maxOf { it.inferenceMs },
                avgEndToTextMs = list.map { it.endToTextMs.toDouble() }.average(),
                avgRtf = if (rtfs.isNotEmpty()) rtfs.average() else null,
                meanMelMs = list.map { it.stages.melMs }.average(),
                meanEncodeMs = list.map { it.stages.encodeMs }.average(),
                meanDecodeMs = list.map { it.stages.decodeMs }.average(),
                meanBatchdMs = list.map { it.stages.batchdMs }.average(),
                meanPromptMs = list.map { it.stages.promptMs }.average(),
                meanSampleMs = list.map { it.stages.sampleMs }.average(),
                meanExtractMs = list.map { it.stages.extractMs }.average(),
                avgCpuPercent = if (cpus.isNotEmpty()) cpus.average() else null,
                peakCpuPercent = cpus.maxOrNull(),
                peakPssKb = list.mapNotNull { it.pssKb }.maxOrNull(),
                peakRssKb = list.mapNotNull { it.rssKb }.maxOrNull(),
                maxSwapKb = list.mapNotNull { it.swapKb }.maxOrNull(),
                speedupVs1T = speedup,
                efficiencyPercent = eff,
                latencyReductionVs4TPct = redVs4,
                uniqueOutputCount = list.map { it.outputDigestHex }.toSet().size
            )
        }
    }
}

/**
 * Normalized Word Error Rate (WER) calculator with exact S/D/I edit backtrace.
 * Never alters or autocorrects displayed user transcripts.
 */
object WerCalculator {

    fun normalizeTokens(text: String): List<String> =
        text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }

    fun compute(reference: String, hypothesis: String): WerResult {
        val ref = normalizeTokens(reference)
        val hyp = normalizeTokens(hypothesis)
        val m = ref.size
        val n = hyp.size

        if (m == 0) {
            return WerResult(
                referenceWords = 0,
                substitutions = 0,
                deletions = 0,
                insertions = n,
                werPercent = if (n == 0) 0.0 else 100.0
            )
        }

        val dp = Array(m + 1) { IntArray(n + 1) }
        for (i in 0..m) dp[i][0] = i
        for (j in 0..n) dp[0][j] = j

        for (i in 1..m) {
            for (j in 1..n) {
                val cost = if (ref[i - 1] == hyp[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j - 1] + cost,
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1
                )
            }
        }

        // Backtrace exact substitutions, deletions, and insertions.
        var i = m
        var j = n
        var subs = 0
        var dels = 0
        var ins = 0
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && dp[i][j] == dp[i - 1][j - 1] + (if (ref[i - 1] == hyp[j - 1]) 0 else 1)) {
                if (ref[i - 1] != hyp[j - 1]) subs += 1
                i -= 1
                j -= 1
            } else if (i > 0 && dp[i][j] == dp[i - 1][j] + 1) {
                dels += 1
                i -= 1
            } else {
                ins += 1
                j -= 1
            }
        }

        val wer = ((subs + dels + ins).toDouble() / m.toDouble()) * 100.0
        return WerResult(
            referenceWords = m,
            substitutions = subs,
            deletions = dels,
            insertions = ins,
            werPercent = wer
        )
    }
}
