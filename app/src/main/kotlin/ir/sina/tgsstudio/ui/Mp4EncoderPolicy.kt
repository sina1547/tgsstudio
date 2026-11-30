package ir.sina.tgsstudio.ui

/**
 * Selects encoders in compatibility order and always retains the baseline MPEG-4 Part 2
 * fallback. FFmpeg's encoder listing is advisory: runtime initialization is verified separately.
 */
internal fun selectMp4EncoderCandidates(availableOutput: String, querySucceeded: Boolean): List<String> {
    val preferred = listOf("h264_mediacodec", "libopenh264")
    val detected = if (querySucceeded) preferred.filter { encoder ->
        availableOutput.lineSequence().any { line -> line.contains(encoder) }
    } else emptyList()
    return (detected + "mpeg4").distinct()
}
