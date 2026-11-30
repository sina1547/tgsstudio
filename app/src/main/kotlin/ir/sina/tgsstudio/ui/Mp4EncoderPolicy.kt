package ir.sina.tgsstudio.ui

/**
 * Selects encoders in compatibility order and always retains the baseline MPEG-4 Part 2
 * fallback. FFmpeg's encoder listing is advisory: runtime initialization is verified separately.
 */
internal fun selectMp4EncoderCandidates(availableOutput: String, querySucceeded: Boolean): List<String> {
    // Prefer portable software H.264 first. Hardware MediaCodec encoders vary by device
    // and may initialize successfully but produce streams that some Android players reject.
    val preferred = listOf("libx264", "libopenh264", "h264_mediacodec")
    val detected = if (querySucceeded) preferred.filter { encoder ->
        availableOutput.lineSequence().any { line ->
            line.trimStart().startsWith("V") && line.contains(encoder)
        }
    } else emptyList()
    return (detected + "mpeg4").distinct()
}
