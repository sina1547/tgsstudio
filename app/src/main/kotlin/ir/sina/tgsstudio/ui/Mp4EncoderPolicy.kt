package ir.sina.tgsstudio.ui

/** Select encoders strictly by the requested codec; H.265 never falls back to H.264. */
internal fun selectMp4EncoderCandidates(
    availableOutput: String,
    querySucceeded: Boolean,
    requestedCodec: String = "h264",
): List<String> {
    val preferred = if (requestedCodec.equals("h265", ignoreCase = true)) {
        listOf("libx265", "hevc_mediacodec")
    } else listOf("libx264", "libopenh264", "h264_mediacodec")
    val detected = if (querySucceeded) preferred.filter { encoder ->
        availableOutput.lineSequence().any { line ->
            line.trimStart().startsWith("V") && line.contains(encoder)
        }
    } else emptyList()
    return if (requestedCodec.equals("h265", ignoreCase = true)) detected else (detected + "mpeg4").distinct()
}

/** Quality controls for the selected MP4 codec. */
internal fun mp4QualityArguments(codec: String, crf: Int = 18): List<String> = when (codec) {
    "libx264" -> listOf("-preset", "medium", "-crf", crf.coerceIn(10, 35).toString(), "-tune", "animation", "-profile:v", "high")
    "libx265" -> listOf("-preset", "medium", "-crf", crf.coerceIn(10, 35).toString(), "-tune", "animation", "-tag:v", "hvc1")
    "libopenh264" -> listOf("-b:v", qualityBitrate(crf), "-maxrate", "16M", "-bufsize", "24M", "-profile:v", "high")
    "h264_mediacodec" -> listOf("-b:v", qualityBitrate(crf), "-maxrate", "16M", "-bufsize", "24M")
    "hevc_mediacodec" -> listOf("-b:v", qualityBitrate(crf), "-tag:v", "hvc1")
    else -> listOf("-q:v", "2")
}

private fun qualityBitrate(crf: Int): String {
    val mbps = (18.0 - (crf.coerceIn(10, 35) - 18) * 0.42).coerceIn(2.0, 15.0)
    return "${mbps.toInt().coerceAtLeast(2)}M"
}

/** Upscale vector MP4 renders for sharper edges while respecting the export edge limit. */
internal fun mp4RenderScale(width: Int, height: Int, maxEdge: Int): Double {
    require(width > 0 && height > 0 && maxEdge > 0)
    return minOf(2.0, maxEdge.toDouble() / maxOf(width, height))
}
