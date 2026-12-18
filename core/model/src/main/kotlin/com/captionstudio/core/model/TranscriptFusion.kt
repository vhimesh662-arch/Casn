package com.captionstudio.core.model

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Compares raw results from several speech engines and fuses them into one
 * transcript.
 *
 * The aligner follows a ROVER-style approach: the highest quality transcript
 * becomes the backbone, every other transcript is aligned to it with an
 * edit-distance alignment that uses timing as a tie breaker, and each word
 * slot is resolved by weighted voting. Disagreements, single-engine words and
 * low-confidence guesses are marked uncertain instead of being presented as
 * certain.
 */
object TranscriptFusion {

    fun fuse(
        transcripts: List<EngineTranscript>,
        language: CaptionLanguage,
    ): FusionResult {
        val tokenized = transcripts
            .distinctBy { it.engine }
            .map { it to tokenize(it).filter { token -> scriptMatches(token, language) } }
        val active = tokenized.filter { it.second.isNotEmpty() }
        val diagnosticsBase = FusionDiagnostics(
            inputEngines = transcripts.map { it.engine }.distinct(),
            engineWordCounts = tokenized.associate { (transcript, tokens) ->
                transcript.engine to tokens.size
            },
        )
        if (active.isEmpty()) {
            return FusionResult(diagnostics = diagnosticsBase)
        }

        val activeEngines = active.map { it.first.engine }
        val totalActiveWeight = activeEngines.sumOf { engineWeight(it) }
        val (backboneTranscript, backboneTokens) = active.maxWithOrNull(
            compareBy<Pair<EngineTranscript, List<EngineToken>>> { engineWeight(it.first.engine) }
                .thenBy { it.second.size }
                .thenBy { it.first.engine.ordinal },
        ) ?: return FusionResult(diagnostics = diagnosticsBase)

        val backboneSlots = backboneTokens.map { token ->
            Slot(
                candidates = mutableListOf(
                    Candidate(backboneTranscript.engine, token),
                ),
            )
        }
        val extraSlotsByAnchor = HashMap<Int, MutableList<Slot>>()

        for ((transcript, tokens) in active) {
            if (transcript.engine == backboneTranscript.engine) continue
            val alignment = align(backboneTokens, tokens)
            for (op in alignment) {
                val token = tokens[op.secondaryIndex]
                if (op.backboneIndex != null) {
                    backboneSlots[op.backboneIndex].candidates.add(
                        Candidate(transcript.engine, token),
                    )
                } else {
                    val anchor = op.anchor.coerceIn(0, backboneTokens.size)
                    val extras = extraSlotsByAnchor.getOrPut(anchor) { mutableListOf() }
                    val existing = extras.firstOrNull { slot ->
                        slot.candidates.any { candidate ->
                            candidate.token.key == token.key &&
                                timingsNear(candidate.token, token, toleranceMs = 450L)
                        }
                    }
                    if (existing != null) {
                        if (existing.candidates.none { it.engine == transcript.engine }) {
                            existing.candidates.add(Candidate(transcript.engine, token))
                        }
                    } else {
                        extras.add(Slot(candidates = mutableListOf(Candidate(transcript.engine, token))))
                    }
                }
            }
        }

        val orderedSlots = ArrayList<Slot>(backboneSlots.size + extraSlotsByAnchor.values.sumOf { it.size })
        for (anchor in 0..backboneTokens.size) {
            val extras = extraSlotsByAnchor[anchor]
            if (extras != null) {
                orderedSlots.addAll(
                    extras.sortedWith(
                        compareBy<Slot>(
                            { it.candidates.minOf { candidate -> candidate.token.startMs } },
                            { it.candidates.first().token.key },
                        ),
                    ),
                )
            }
            if (anchor < backboneSlots.size) {
                orderedSlots.add(backboneSlots[anchor])
            }
        }

        val rawWords = orderedSlots.map { slot ->
            vote(slot, activeEngines, totalActiveWeight)
        }

        var discardedRepeated = 0
        val deduplicated = ArrayList<DraftWord>(rawWords.size)
        for (word in rawWords) {
            val previous = deduplicated.lastOrNull()
            if (previous != null && previous.key == word.key && isRepeatedHallucination(previous, word)) {
                discardedRepeated += 1
                if (word.confidence > previous.confidence && word.sources.size > previous.sources.size) {
                    deduplicated[deduplicated.lastIndex] = word
                }
                continue
            }
            deduplicated.add(word)
        }

        var discardedLowConfidence = 0
        val kept = deduplicated.filter { word ->
            val lowConfidence = (word.confidence < 0.16f && word.sources.size == 1) ||
                (word.sources.size == 1 && activeEngines.size >= 2 && word.averageConfidence < 0.20f) ||
                (
                    word.sources.size == 1 &&
                        activeEngines.size >= 2 &&
                        (word.endMs - word.startMs) < 25L &&
                        word.averageConfidence < 0.45f
                    )
            if (lowConfidence) discardedLowConfidence += 1
            !lowConfidence
        }

        val timed = reconcileTimings(kept)
        val readable = restoreReadability(timed, language)
        val fusedWords = readable.map { word ->
            FusedWord(
                text = word.finalText,
                startMs = word.startMs,
                endMs = word.endMs,
                confidence = word.confidence.coerceIn(0f, 1f),
                agreement = word.sources.size,
                sources = word.sources,
                alternatives = word.alternatives,
                uncertain = word.uncertain,
            )
        }
        val cues = buildCues(fusedWords)
        val diagnostics = diagnosticsBase.copy(
            agreedWords = fusedWords.count { it.agreement >= 2 },
            singleEngineWords = fusedWords.count { it.agreement == 1 },
            uncertainWords = fusedWords.count { it.uncertain },
            discardedRepeatedWords = discardedRepeated,
            discardedLowConfidenceWords = discardedLowConfidence,
        )
        return FusionResult(
            words = fusedWords,
            cues = cues,
            diagnostics = diagnostics,
            durationMs = fusedWords.maxOfOrNull { it.endMs } ?: 0L,
        )
    }

    private data class EngineToken(
        val engine: SpeechEngineType,
        val rawText: String,
        val core: String,
        val key: String,
        val suffix: String,
        val startMs: Long,
        val endMs: Long,
        val confidence: Float,
    )

    private data class Candidate(
        val engine: SpeechEngineType,
        val token: EngineToken,
    )

    private data class Slot(
        val candidates: MutableList<Candidate>,
    )

    private data class DraftWord(
        val key: String,
        val core: String,
        val suffix: String,
        val startMs: Long,
        val endMs: Long,
        val confidence: Float,
        val averageConfidence: Float,
        val sources: Set<SpeechEngineType>,
        val alternatives: List<String>,
        val uncertain: Boolean,
        val supportScore: Double,
        val finalText: String = "",
    )

    private data class TokenText(
        val core: String,
        val suffix: String,
    )

    private data class AlignmentOp(
        val backboneIndex: Int?,
        val secondaryIndex: Int,
        val anchor: Int,
    )

    private fun engineWeight(engine: SpeechEngineType): Double = when (engine) {
        SpeechEngineType.WHISPER -> 1.15
        SpeechEngineType.ANDROID_SPEECH -> 1.0
        SpeechEngineType.VOSK -> 0.9
    }

    private fun sanitizeConfidence(value: Float): Float {
        if (!value.isFinite()) return 0.6f
        return value.coerceIn(0f, 1f)
    }

    private fun tokenize(transcript: EngineTranscript): List<EngineToken> {
        val engine = transcript.engine
        val tokens = ArrayList<EngineToken>()
        val rawWords = transcript.words
        if (rawWords.isNotEmpty()) {
            for (word in rawWords) {
                val text = word.word.trim()
                if (text.isEmpty()) continue
                val parts = text.split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.size <= 1) {
                    addToken(
                        tokens = tokens,
                        engine = engine,
                        raw = text,
                        startMs = word.startMs,
                        endMs = word.endMs,
                        confidence = sanitizeConfidence(word.confidence),
                    )
                } else {
                    val start = max(0L, word.startMs)
                    val end = max(start + parts.size * 40L, word.endMs)
                    val totalWeight = parts.sumOf { max(1, it.length) }
                    var consumed = 0
                    for (part in parts) {
                        val partStart = start + ((end - start) * consumed) / totalWeight
                        consumed += max(1, part.length)
                        val partEnd = start + ((end - start) * consumed) / totalWeight
                        addToken(
                            tokens = tokens,
                            engine = engine,
                            raw = part,
                            startMs = partStart,
                            endMs = max(partEnd, partStart + 30L),
                            confidence = sanitizeConfidence(word.confidence),
                        )
                    }
                }
            }
        } else if (transcript.segments.isNotEmpty()) {
            for (segment in transcript.segments) {
                val parts = segment.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
                if (parts.isEmpty()) continue
                val start = max(0L, segment.startMs)
                val rawEnd = max(segment.endMs, start)
                val end = max(rawEnd, start + parts.size * 60L)
                val totalWeight = parts.sumOf { max(1, it.length) }
                var consumed = 0
                for (part in parts) {
                    val partStart = start + ((end - start) * consumed) / totalWeight
                    consumed += max(1, part.length)
                    val partEnd = start + ((end - start) * consumed) / totalWeight
                    addToken(
                        tokens = tokens,
                        engine = engine,
                        raw = part,
                        startMs = partStart,
                        endMs = max(partEnd, partStart + 30L),
                        confidence = 0.62f,
                    )
                }
            }
        } else if (transcript.text.isNotBlank()) {
            val parts = transcript.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
            parts.forEachIndexed { index, part ->
                val start = index * 280L
                addToken(
                    tokens = tokens,
                    engine = engine,
                    raw = part,
                    startMs = start,
                    endMs = start + 250L,
                    confidence = 0.45f,
                )
            }
        }

        if (tokens.isEmpty()) return emptyList()
        // Some recognizers occasionally leave timestamps empty. Detect an
        // all-zero run and lay those words out sequentially instead.
        val zeroTimed = tokens.count { it.startMs <= 0L && it.endMs <= 0L }
        val normalized = if (tokens.size > 1 && zeroTimed > tokens.size / 2) {
            tokens.mapIndexed { index, token ->
                val start = index * 280L
                token.copy(startMs = start, endMs = start + 250L)
            }
        } else {
            tokens
        }
        return normalized.map { token ->
            val start = max(0L, token.startMs)
            val end = max(token.endMs, start + 60L)
            token.copy(startMs = start, endMs = end)
        }
    }

    /**
     * Keeps only words written in the chosen language's script. Phone Voice
     * and some recognizers return romanized Hindi (Hinglish) or English even
     * when Hindi captions were requested; mixing those with Devanagari words
     * produced confusing captions, so such words are dropped before voting.
     * Numbers and symbols are shared by every language and always kept.
     */
    private fun scriptMatches(token: EngineToken, language: CaptionLanguage): Boolean {
        val letters = token.core.filter { it.isLetter() }
        if (letters.isEmpty()) return true
        return when (language) {
            CaptionLanguage.HINDI ->
                letters.any { it.code in DEVANAGARI_START..DEVANAGARI_END }
            CaptionLanguage.ENGLISH ->
                letters.any { letter ->
                    val code = letter.code
                    (code in LATIN_BASIC_START..LATIN_BASIC_END) ||
                        (code in LATIN_EXTENDED_START..LATIN_EXTENDED_END)
                }
        }
    }

    private fun addToken(
        tokens: MutableList<EngineToken>,
        engine: SpeechEngineType,
        raw: String,
        startMs: Long,
        endMs: Long,
        confidence: Float,
    ) {
        val tokenText = splitTokenText(raw) ?: return
        val key = normalizeKey(tokenText.core)
        if (key.isEmpty()) return
        tokens.add(
            EngineToken(
                engine = engine,
                rawText = raw,
                core = tokenText.core,
                key = key,
                suffix = tokenText.suffix,
                startMs = startMs,
                endMs = endMs,
                confidence = confidence,
            ),
        )
    }

    internal fun normalizeKey(raw: String): String {
        val normalized = Normalizer.normalize(raw, Normalizer.Form.NFC)
            .lowercase(Locale.ROOT)
        val builder = StringBuilder(normalized.length)
        var index = 0
        while (index < normalized.length) {
            val codePoint = normalized.codePointAt(index)
            val type = Character.getType(codePoint)
            val keep = Character.isLetterOrDigit(codePoint) ||
                type == Character.NON_SPACING_MARK.toInt() ||
                type == Character.COMBINING_SPACING_MARK.toInt() ||
                type == Character.ENCLOSING_MARK.toInt()
            if (keep) builder.appendCodePoint(codePoint)
            index += Character.charCount(codePoint)
        }
        return builder.toString()
    }

    private fun splitTokenText(raw: String): TokenText? {
        var value = raw.trim()
        if (value.isEmpty()) return null
        while (value.isNotEmpty() && value.first() in LEADING_TRIM) {
            value = value.substring(1)
        }
        var suffixBuilder = StringBuilder()
        while (value.isNotEmpty() && value.last() in TRAILING_PUNCTUATION) {
            suffixBuilder.insert(0, value.last())
            value = value.dropLast(1)
        }
        while (value.isNotEmpty() && value.last() in TRAILING_TRIM) {
            value = value.dropLast(1)
        }
        value = value.trim()
        if (value.isEmpty()) return null
        val suffix = cleanSuffix(suffixBuilder.toString())
        return TokenText(core = value, suffix = suffix)
    }

    private fun cleanSuffix(raw: String): String {
        if (raw.isEmpty()) return ""
        var result = ""
        for (character in raw) {
            if (character !in TRAILING_PUNCTUATION) continue
            if (result.isEmpty()) {
                result = character.toString()
            } else if (result.last() != character) {
                result += character
            }
        }
        if (result.length > 2) result = result.takeLast(2)
        return result
    }

    private fun timingsNear(first: EngineToken, second: EngineToken, toleranceMs: Long): Boolean {
        val overlap = min(first.endMs, second.endMs) - max(first.startMs, second.startMs)
        if (overlap >= -toleranceMs) return true
        val distance = when {
            first.endMs < second.startMs -> second.startMs - first.endMs
            else -> first.startMs - second.endMs
        }
        return distance <= toleranceMs
    }

    private fun overlapRatio(first: EngineToken, second: EngineToken): Double {
        val overlap = min(first.endMs, second.endMs) - max(first.startMs, second.startMs)
        if (overlap <= 0L) return 0.0
        val shorter = min(first.endMs - first.startMs, second.endMs - second.startMs)
            .coerceAtLeast(1L)
        return (overlap.toDouble() / shorter.toDouble()).coerceIn(0.0, 1.0)
    }

    private fun gapBetween(first: EngineToken, second: EngineToken): Long = when {
        first.endMs < second.startMs -> second.startMs - first.endMs
        second.endMs < first.startMs -> first.startMs - second.endMs
        else -> 0L
    }

    private fun substitutionCost(first: EngineToken, second: EngineToken): Double {
        if (first.key == second.key) {
            return if (gapBetween(first, second) <= 350L || overlapRatio(first, second) > 0.0) {
                0.0
            } else {
                0.15
            }
        }
        val overlap = overlapRatio(first, second)
        return when {
            overlap >= 0.20 -> 0.55
            gapBetween(first, second) <= 220L -> 1.15
            else -> 2.05
        }
    }

    private fun align(
        backbone: List<EngineToken>,
        secondary: List<EngineToken>,
    ): List<AlignmentOp> {
        val result = ArrayList<AlignmentOp>(secondary.size)
        alignHirschberg(backbone, 0, backbone.size, secondary, 0, secondary.size, result)
        return result
    }

    private fun alignHirschberg(
        backbone: List<EngineToken>,
        aStart: Int,
        aEnd: Int,
        secondary: List<EngineToken>,
        bStart: Int,
        bEnd: Int,
        out: MutableList<AlignmentOp>,
    ) {
        val n = aEnd - aStart
        val m = bEnd - bStart
        if (n == 0) {
            for (j in bStart until bEnd) {
                out.add(AlignmentOp(backboneIndex = null, secondaryIndex = j, anchor = aStart))
            }
            return
        }
        if (m == 0) return

        if (n <= 1 || m <= 1 || n * m <= ALIGNMENT_DP_THRESHOLD) {
            alignSmall(backbone, aStart, aEnd, secondary, bStart, bEnd, out)
            return
        }

        val mid = aStart + n / 2
        val forward = prefixCosts(backbone, aStart, mid, secondary, bStart, bEnd)
        val backward = suffixCosts(backbone, mid, aEnd, secondary, bStart, bEnd)
        var split = 0
        var best = Double.POSITIVE_INFINITY
        for (j in 0..m) {
            val cost = forward[j] + backward[j]
            if (cost < best - 1e-9) {
                best = cost
                split = j
            }
        }
        val bMid = bStart + split
        alignHirschberg(backbone, aStart, mid, secondary, bStart, bMid, out)
        alignHirschberg(backbone, mid, aEnd, secondary, bMid, bEnd, out)
    }

    private fun alignSmall(
        backbone: List<EngineToken>,
        aStart: Int,
        aEnd: Int,
        secondary: List<EngineToken>,
        bStart: Int,
        bEnd: Int,
        out: MutableList<AlignmentOp>,
    ) {
        val n = aEnd - aStart
        val m = bEnd - bStart
        val cols = m + 1
        val costs = DoubleArray((n + 1) * cols)
        val moves = ByteArray((n + 1) * cols) // 1 diag, 2 up (backbone deletion), 3 left (secondary insert)
        for (i in 0..n) {
            costs[i * cols] = i * DELETION_COST
            if (i > 0) moves[i * cols] = 2
        }
        for (j in 0..m) {
            costs[j] = j * INSERTION_COST
            if (j > 0) moves[j] = 3
        }
        for (i in 1..n) {
            val aToken = backbone[aStart + i - 1]
            for (j in 1..m) {
                val bToken = secondary[bStart + j - 1]
                val diag = costs[(i - 1) * cols + (j - 1)] + substitutionCost(aToken, bToken)
                val up = costs[(i - 1) * cols + j] + DELETION_COST
                val left = costs[i * cols + (j - 1)] + INSERTION_COST
                val index = i * cols + j
                when {
                    diag <= up && diag <= left -> {
                        costs[index] = diag
                        moves[index] = 1
                    }

                    up <= left -> {
                        costs[index] = up
                        moves[index] = 2
                    }

                    else -> {
                        costs[index] = left
                        moves[index] = 3
                    }
                }
            }
        }

        val reversed = ArrayList<AlignmentOp>()
        var i = n
        var j = m
        while (i > 0 || j > 0) {
            when (moves[i * cols + j].toInt()) {
                1 -> {
                    val aIndex = aStart + i - 1
                    val bIndex = bStart + j - 1
                    val aToken = backbone[aIndex]
                    val bToken = secondary[bIndex]
                    if (aToken.key == bToken.key || gapBetween(aToken, bToken) <= 500L) {
                        reversed.add(AlignmentOp(aIndex, bIndex, anchor = aIndex))
                    } else {
                        // Treat distant mismatches as a missing word plus an insertion.
                        reversed.add(AlignmentOp(null, bIndex, anchor = aIndex))
                    }
                    i -= 1
                    j -= 1
                }

                2 -> i -= 1

                else -> {
                    reversed.add(AlignmentOp(backboneIndex = null, secondaryIndex = bStart + j - 1, anchor = aStart + i))
                    j -= 1
                }
            }
        }
        for (index in reversed.indices.reversed()) {
            out.add(reversed[index])
        }
    }

    private fun prefixCosts(
        backbone: List<EngineToken>,
        aStart: Int,
        aEnd: Int,
        secondary: List<EngineToken>,
        bStart: Int,
        bEnd: Int,
    ): DoubleArray {
        val m = bEnd - bStart
        var previous = DoubleArray(m + 1) { it * INSERTION_COST }
        for (i in aStart until aEnd) {
            val current = DoubleArray(m + 1)
            current[0] = (i - aStart + 1) * DELETION_COST
            val aToken = backbone[i]
            for (j in 1..m) {
                val bToken = secondary[bStart + j - 1]
                val diag = previous[j - 1] + substitutionCost(aToken, bToken)
                val up = previous[j] + DELETION_COST
                val left = current[j - 1] + INSERTION_COST
                current[j] = min(diag, min(up, left))
            }
            previous = current
        }
        return previous
    }

    private fun suffixCosts(
        backbone: List<EngineToken>,
        aStart: Int,
        aEnd: Int,
        secondary: List<EngineToken>,
        bStart: Int,
        bEnd: Int,
    ): DoubleArray {
        val m = bEnd - bStart
        var previous = DoubleArray(m + 1) { it * INSERTION_COST }
        var aCount = 0
        for (i in aEnd - 1 downTo aStart) {
            aCount += 1
            val current = DoubleArray(m + 1)
            current[0] = aCount * DELETION_COST
            val aToken = backbone[i]
            for (k in 1..m) {
                val bToken = secondary[bEnd - k]
                val diag = previous[k - 1] + substitutionCost(aToken, bToken)
                val up = previous[k] + DELETION_COST
                val left = current[k - 1] + INSERTION_COST
                current[k] = min(diag, min(up, left))
            }
            previous = current
        }
        return DoubleArray(m + 1) { j -> previous[m - j] }
    }

    private fun vote(
        slot: Slot,
        activeEngines: List<SpeechEngineType>,
        totalActiveWeight: Double,
    ): DraftWord {
        val byEngine = LinkedHashMap<SpeechEngineType, Candidate>()
        for (candidate in slot.candidates) {
            val existing = byEngine[candidate.engine]
            if (existing == null ||
                candidate.token.confidence * engineWeight(candidate.engine) >
                existing.token.confidence * engineWeight(existing.engine)
            ) {
                byEngine[candidate.engine] = candidate
            }
        }
        val candidates = byEngine.values.toList()
        val groups = candidates.groupBy { it.token.key }.map { (key, group) ->
            val support = group.sumOf { candidate ->
                engineWeight(candidate.engine) * (0.5 + 0.5 * candidate.token.confidence)
            }
            val weightSum = group.sumOf { engineWeight(it.engine) }
            val averageConfidence = if (weightSum > 0.0) {
                group.sumOf { engineWeight(it.engine) * it.token.confidence }.toFloat() /
                    weightSum.toFloat()
            } else {
                0f
            }
            VoteGroup(key, group, support, averageConfidence)
        }.sortedWith(
            compareByDescending<VoteGroup> { it.support }
                .thenByDescending { it.group.size }
                .thenByDescending { it.averageConfidence }
                .thenBy { it.key },
        )

        val best = groups.first()
        val runnerUp = groups.getOrNull(1)
        val representative = best.group.maxWithOrNull(
            compareBy<Candidate> { engineWeight(it.engine) }
                .thenBy { it.token.confidence },
        ) ?: best.group.first()

        val suffixScores = best.group
            .groupBy { it.token.suffix }
            .mapValues { (_, group) -> group.sumOf { engineWeight(it.engine) } }
            .toList()
            .sortedWith(
                compareByDescending<Pair<String, Double>> { it.second }
                    .thenByDescending { it.first.isNotEmpty() },
            )
        val suffix = suffixScores.firstOrNull()?.first.orEmpty()

        val start = weightedTime(best.group) { it.token.startMs }.roundToLong()
        val end = weightedTime(best.group) { it.token.endMs }.roundToLong()
        val sourceWeights = best.group.sumOf { engineWeight(it.engine) }
        val coverage = if (totalActiveWeight > 0.0) {
            (sourceWeights / totalActiveWeight).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        val confidence = (
            0.55f * best.averageConfidence + 0.45f * coverage.toFloat()
            ).coerceIn(0f, 1f)

        val closeRunnerUp = runnerUp != null && (
            best.support - runnerUp.support <= max(0.12, best.support * 0.16)
            )
        val uncertain = when {
            runnerUp != null && closeRunnerUp -> true
            best.group.size == 1 && activeEngines.size >= 2 -> true
            best.averageConfidence < 0.38f -> true
            best.group.size == 1 && best.averageConfidence < 0.45f -> true
            else -> false
        }
        val alternatives = groups.drop(1).map { group ->
            group.group.maxByOrNull { engineWeight(it.engine) * it.token.confidence }
                ?.let { it.token.core + it.token.suffix }
                .orEmpty()
        }.filter { it.isNotBlank() }.distinct().take(4)

        return DraftWord(
            key = best.key,
            core = representative.token.core,
            suffix = suffix,
            startMs = if (end > 0L && start <= 0L && end <= 0L) 0L else start,
            endMs = end,
            confidence = confidence,
            averageConfidence = best.averageConfidence,
            sources = best.group.map { it.engine }.toSet(),
            alternatives = alternatives,
            uncertain = uncertain,
            supportScore = best.support,
        )
    }

    private fun weightedTime(
        candidates: List<Candidate>,
        selector: (Candidate) -> Long,
    ): Double {
        var total = 0.0
        var weightSum = 0.0
        for (candidate in candidates) {
            val weight = engineWeight(candidate.engine) * (0.4 + 0.6 * candidate.token.confidence)
            if (weight <= 0.0) continue
            total += selector(candidate).toDouble() * weight
            weightSum += weight
        }
        return if (weightSum > 0.0) total / weightSum else 0.0
    }

    private data class VoteGroup(
        val key: String,
        val group: List<Candidate>,
        val support: Double,
        val averageConfidence: Float,
    )

    private fun isRepeatedHallucination(previous: DraftWord, current: DraftWord): Boolean {
        val closeInTime = current.startMs <= previous.endMs + 90L || abs(current.startMs - previous.startMs) <= 140L
        if (!closeInTime) return false
        if (previous.sources.size >= 2 && current.sources.size >= 2) return false
        if (previous.sources.size == 1 && current.sources.size == 1) return true
        if (current.sources.size == 1 && previous.sources.size >= 2) return true
        return previous.sources.size == 1 && current.sources.size >= 2
    }

    private fun reconcileTimings(words: List<DraftWord>): List<DraftWord> {
        if (words.isEmpty()) return words
        val result = words.toMutableList()
        var cursor = 0L
        for (index in result.indices) {
            val word = result[index]
            val start = maxOf(word.startMs, cursor).coerceAtLeast(0L)
            val end = maxOf(word.endMs, start + 60L)
            result[index] = word.copy(startMs = start, endMs = end)
            cursor = end + 10L
        }
        return result
    }

    private fun restoreReadability(
        words: List<DraftWord>,
        language: CaptionLanguage,
    ): List<DraftWord> {
        if (words.isEmpty()) return words
        val sentenceEnd = if (language == CaptionLanguage.HINDI) '।' else '.'
        val result = words.toMutableList()
        var newSentence = true
        var wordsSinceSentence = 0
        for (index in result.indices) {
            val word = result[index]
            var suffix = word.suffix
            if (language == CaptionLanguage.HINDI && suffix.endsWith('.')) {
                suffix = suffix.dropLast(1) + sentenceEnd
            }
            val suffixHasSentenceEnd = suffix.any { it in SENTENCE_END_CHARS }
            val isLast = index == result.lastIndex
            val gapToNext = if (isLast) Long.MAX_VALUE else {
                max(0L, result[index + 1].startMs - word.endMs)
            }
            if (!suffixHasSentenceEnd && isLast) {
                suffix += sentenceEnd
            } else if (!suffixHasSentenceEnd && gapToNext >= 750L) {
                suffix += sentenceEnd
            } else if (!suffixHasSentenceEnd && gapToNext in 380L..749L &&
                !suffix.contains(',') && wordsSinceSentence >= 2
            ) {
                suffix += ","
            } else if (!suffixHasSentenceEnd && wordsSinceSentence >= 18) {
                suffix += sentenceEnd
            } else if (suffix.endsWith(',') && gapToNext >= 750L) {
                suffix = suffix.dropLast(1) + sentenceEnd
            }

            var core = word.core
            if (newSentence && language != CaptionLanguage.HINDI && core.isNotEmpty()) {
                core = core.replaceFirstChar { character ->
                    if (character.isLowerCase()) character.titlecase(Locale.ROOT) else character.toString()
                }
            } else if (newSentence && core.isNotEmpty() && core.first().isLowerCase()) {
                core = core.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            val finalText = core + cleanSuffix(suffix)
            result[index] = word.copy(finalText = finalText)
            wordsSinceSentence += 1
            val terminal = cleanSuffix(suffix).any { it in SENTENCE_END_CHARS }
            if (terminal) {
                newSentence = true
                wordsSinceSentence = 0
            } else {
                newSentence = false
            }
        }
        return result
    }

    private fun buildCues(words: List<FusedWord>): List<CaptionCue> {
        if (words.isEmpty()) return emptyList()
        val cues = mutableListOf<CaptionCue>()
        val current = mutableListOf<FusedWord>()

        fun flush() {
            if (current.isEmpty()) return
            val start = current.first().startMs.coerceAtLeast(0L)
            val end = max(current.last().endMs, start + 200L)
            cues += CaptionCue(
                index = cues.size + 1,
                startMs = start,
                endMs = end,
                text = current.joinToString(" ") { it.text },
                uncertain = current.any { it.uncertain },
            )
            current.clear()
        }

        for (word in words) {
            if (current.isNotEmpty()) {
                val gap = word.startMs - current.last().endMs
                val currentChars = current.sumOf { it.text.length } + current.size - 1
                val previousEndsSentence = current.last().text.lastOrNull()
                    ?.let { it in SENTENCE_END_CHARS } == true
                if (gap > 900L ||
                    previousEndsSentence ||
                    current.size >= 7 ||
                    currentChars + 1 + word.text.length > 44
                ) {
                    flush()
                }
            }
            current += word
        }
        flush()
        return cues
    }

    private val LEADING_TRIM = charArrayOf(
        '"', '\'', '“', '”', '‘', '’', '(', ')', '[', ']', '{', '}', '«', '»', '-', '–', '—',
    ).toSet()

    private val TRAILING_TRIM = charArrayOf(
        '"', '\'', '“', '”', '‘', '’', '(', ')', '[', ']', '{', '}', '»',
    ).toSet()

    private val TRAILING_PUNCTUATION = charArrayOf(
        '.', ',', '!', '?', '।', ';', ':', '…',
    ).toSet()

    private val SENTENCE_END_CHARS = charArrayOf('.', '!', '?', '।', '…').toSet()

    private const val DELETION_COST = 1.0
    private const val INSERTION_COST = 1.0
    private const val ALIGNMENT_DP_THRESHOLD = 4096
    private const val DEVANAGARI_START = 0x0900
    private const val DEVANAGARI_END = 0x097F
    private const val LATIN_BASIC_START = 0x41
    private const val LATIN_BASIC_END = 0x7A
    private const val LATIN_EXTENDED_START = 0x00C0
    private const val LATIN_EXTENDED_END = 0x024F
}
