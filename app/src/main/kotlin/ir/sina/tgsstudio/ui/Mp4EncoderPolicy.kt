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


/** Higher-quality H.264 settings for vector animation and sharp edges. */
internal fun mp4QualityArguments(codec: String): List<String> = when (codec) {
    "libx264" -> listOf(
        "-preset", "medium",
        "-crf", "15",
        "-tune", "animation",
        "-profile:v", "high",
    )
    "libopenh264" -> listOf(
        "-b:v", "12M",
        "-maxrate", "16M",
        "-bufsize", "24M",
        "-profile:v", "high",
    )
    "h264_mediacodec" -> listOf(
        "-b:v", "12M",
        "-maxrate", "16M",
        "-bufsize", "24M",
    )
    else -> listOf("-q:v", "2")
}

/** Upscale vector MP4 renders for sharper edges while respecting the export edge limit. */
internal fun mp4RenderScale(width: Int, height: Int, maxEdge: Int): Double {
    require(width > 0 && height > 0 && maxEdge > 0)
    return minOf(2.0, maxEdge.toDouble() / maxOf(width, height))
}
