package ir.sina.tgsstudio.ui

import android.content.Context
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.drawable.AnimatedImageDrawable
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.renderer.Scene
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.hasDrawableContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

enum class AnimationOutput { MP4, GIF, WEBM, WEBP }

data class AnimationExportResult(val bytes: Long, val frames: Int, val width: Int, val height: Int, val fps: Int)

data class AnimationExportSettings(
    val fps: Int = 0,
    val maxDimension: Int = 0,
    val mp4Codec: String = "h264",
    val mp4Crf: Int = 18,
    val gifColors: Int = 128,
    val webmCrf: Int = 30,
    val webmTargetBytes: Int = 256 * 1024,
    val webpQuality: Int = 88,
) {
    fun normalized() = copy(
        fps = fps.coerceIn(0, 60),
        maxDimension = maxDimension.coerceIn(0, 2048),
        mp4Codec = if (mp4Codec.equals("h265", true)) "h265" else "h264",
        mp4Crf = mp4Crf.coerceIn(10, 35),
        gifColors = gifColors.coerceIn(16, 256),
        webmCrf = webmCrf.coerceIn(10, 50),
        webmTargetBytes = webmTargetBytes.coerceIn(0, 10 * 1024 * 1024),
        webpQuality = webpQuality.coerceIn(1, 100),
    )
}

enum class AnimationExportStage { RENDERING, ENCODING, VERIFYING, SAVING, COMPLETE }

data class AnimationExportProgress(
    val stage: AnimationExportStage,
    val percent: Int,
    val completedFrames: Int,
    val totalFrames: Int,
    val width: Int,
    val height: Int,
    val fps: Int,
    val format: AnimationOutput,
    val outputBytes: Long = 0L,
    val remainingMs: Long? = null,
)

private data class AudioInput(val path: String, val delaySeconds: Double, val trimStartSeconds: Double, val durationSeconds: Double)

/**
 * Offline animation exporter. Frames are drawn by the same Compose scene renderer used by the editor,
 * then encoded locally with FFmpegKit. Transparent formats never paint the document's editor background.
 */
object AnimationExporter {
    private const val MAX_EDGE = 2048
    private const val MAX_FRAMES = 1800

    suspend fun export(
        context: Context,
        doc: LottieDocument,
        output: AnimationOutput,
        destination: Uri,
        settings: AnimationExportSettings = AnimationExportSettings(),
        onProgress: (AnimationExportProgress) -> Unit = {},
    ): AnimationExportResult = withContext(Dispatchers.IO) {
        require(doc.width > 0 && doc.height > 0) { "Canvas dimensions are invalid." }
        val options = settings.normalized()
        val sourceFps = doc.frameRate.coerceIn(1.0, 120.0)
        val fps = (options.fps.takeIf { it > 0 } ?: sourceFps.roundToInt()).coerceIn(1, 60)
        val duration = ((doc.outPoint - doc.inPoint) / sourceFps).coerceAtLeast(1.0 / fps)
        val frameCount = ceil(duration * fps).toInt().coerceAtLeast(1)
        require(frameCount <= MAX_FRAMES) { "Animation is too long for on-device export ($frameCount frames; limit $MAX_FRAMES)." }

        val maxEdge = options.maxDimension.takeIf { it > 0 } ?: if (output == AnimationOutput.MP4) 1920 else MAX_EDGE
        val fit = if (output == AnimationOutput.MP4) {
            mp4RenderScale(doc.width, doc.height, maxEdge)
        } else minOf(1.0, maxEdge.toDouble() / maxOf(doc.width, doc.height))
        var width = (doc.width * fit).roundToInt().coerceAtLeast(2)
        var height = (doc.height * fit).roundToInt().coerceAtLeast(2)
        if (width % 2 != 0) width--
        if (height % 2 != 0) height--

        val workDir = File(context.cacheDir, "tgs-animation-${System.currentTimeMillis()}").apply { mkdirs() }
        val startedAt = SystemClock.elapsedRealtime()
        val mainHandler = Handler(Looper.getMainLooper())
        var lastPercent = 0
        fun report(stage: AnimationExportStage, percent: Int, completedFrames: Int = 0, bytes: Long = 0L) {
            val bounded = percent.coerceIn(lastPercent, 100)
            lastPercent = bounded
            val elapsed = (SystemClock.elapsedRealtime() - startedAt).coerceAtLeast(0L)
            val remaining = if (bounded in 1..99) (elapsed * (100 - bounded) / bounded).coerceAtLeast(0L) else null
            val update = AnimationExportProgress(stage, bounded, completedFrames, frameCount, width, height, fps, output, bytes, remaining)
            mainHandler.post { onProgress(update) }
        }
        var fallbackRenderer: LottieFrameRenderer? = null
        try {
            report(AnimationExportStage.RENDERING, 0)
            val builder = SceneBuilder(doc)
            val mp4Background = documentBackground(doc)
            val audioTracks = readAudioTracks(doc)
            val preferLottieForImportedTgs = requiresLottieRendererForImportedTgs(doc)
            var expectsAlpha = false
            var renderedAnyContent = false
            for (index in 0 until frameCount) {
                val frame = (doc.inPoint + index * sourceFps / fps).coerceAtMost(doc.outPoint - 0.0001)
                val scene = builder.build(frame)
                val background = if (output == AnimationOutput.MP4) mp4Background else null
                // Imported TGS uses Airbnb Lottie first; native drawing is a second chance when
                // Lottie parses a composition but returns an empty frame. Native projects keep their
                // existing native-first path.
                var nativeFailure: Exception? = null
                val nativeImage = if (!preferLottieForImportedTgs && scene.unsupported.isEmpty() && scene.hasDrawableContent()) {
                    try {
                        renderFrame(scene, width, height, background, doc.width, doc.height, context.contentResolver).let { candidate ->
                            if (hasVisiblePixels(candidate, background)) candidate
                            else {
                                candidate.recycle()
                                null
                            }
                        }
                    } catch (failure: Exception) {
                        nativeFailure = failure
                        null
                    }
                } else null
                val image = if (preferLottieForImportedTgs) {
                    // Lottie is the primary renderer for imported compositions. Some imported
                    // assets are parsed but produce an empty bitmap in LottieDrawable; in that
                    // case try the native scene renderer before declaring the frame unusable.
                    val lottieAttempt = runCatching {
                        val renderer = fallbackRenderer ?: LottieFrameRenderer(doc, width, height, contentResolver = context.contentResolver)
                            .also { fallbackRenderer = it }
                        renderer.render(frame, background)
                    }
                    val lottieImage = lottieAttempt.getOrNull()
                    val chosen = if (lottieImage != null && hasVisiblePixels(lottieImage, background)) {
                        lottieImage
                    } else {
                        lottieImage?.recycle()
                        val nativeAttempt = if (scene.unsupported.isEmpty() && scene.hasDrawableContent()) {
                            runCatching { renderFrame(scene, width, height, background, doc.width, doc.height, context.contentResolver) }
                        } else null
                        val nativeImageForFrame = nativeAttempt?.getOrNull()
                        if (nativeImageForFrame != null && hasVisiblePixels(nativeImageForFrame, background)) {
                            nativeImageForFrame
                        } else {
                            nativeImageForFrame?.recycle()
                            val lottieError = lottieAttempt.exceptionOrNull()?.let {
                                "${it.javaClass.simpleName}: ${it.message ?: "no details"}"
                            } ?: "rendered no visible pixels"
                            val nativeError = nativeAttempt?.exceptionOrNull()?.let {
                                "${it.javaClass.simpleName}: ${it.message ?: "no details"}"
                            } ?: if (scene.unsupported.isNotEmpty()) {
                                "unsupported features: ${scene.unsupported.joinToString()}"
                            } else "rendered no visible pixels"
                            throw IllegalStateException(
                                "Imported TGS frame $index is blank in both renderers. " +
                                    "Lottie: $lottieError. Native: $nativeError."
                            )
                        }
                    }
                    val videoOnly = scene.videoOnly()
                    if (videoOnly.layers.isNotEmpty()) {
                        val overlay = renderFrame(videoOnly, width, height, null, doc.width, doc.height, context.contentResolver)
                        android.graphics.Canvas(chosen).drawBitmap(overlay, 0f, 0f, null)
                        overlay.recycle()
                    }
                    chosen
                } else nativeImage ?: try {
                    val renderer = fallbackRenderer ?: LottieFrameRenderer(doc, width, height, contentResolver = context.contentResolver)
                        .also { fallbackRenderer = it }
                    val fallback = renderer.render(frame, background)
                    val videoOnly = scene.videoOnly()
                    if (videoOnly.layers.isNotEmpty()) {
                        val overlay = renderFrame(videoOnly, width, height, null, doc.width, doc.height, context.contentResolver)
                        android.graphics.Canvas(fallback).drawBitmap(overlay, 0f, 0f, null)
                        overlay.recycle()
                    }
                    fallback
                } catch (fallbackFailure: Exception) {
                    val nativeDetail = nativeFailure?.let {
                        " Native renderer: ${it.javaClass.simpleName}: ${it.message ?: "no details"}."
                    }.orEmpty()
                    val unsupportedDetail = scene.unsupported.takeIf { it.isNotEmpty() }
                        ?.joinToString().orEmpty()
                    throw IllegalStateException(
                        "TGS frame $index could not be rendered. Lottie fallback: " +
                            "${fallbackFailure.javaClass.simpleName}: ${fallbackFailure.message ?: "no details"}." +
                            nativeDetail +
                            if (unsupportedDetail.isNotBlank()) " Unsupported native features: $unsupportedDetail." else "",
                        fallbackFailure,
                    )
                }
                if (hasVisiblePixels(image, background)) renderedAnyContent = true
                if (index == 0) expectsAlpha = hasTransparentPixels(image)
                val frameFile = File(workDir, String.format(Locale.US, "frame-%06d.png", index))
                check(frameFile.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }) { "Could not write frame $index." }
                image.recycle()
                report(AnimationExportStage.RENDERING, ((index + 1) * 55.0 / frameCount).toInt(), index + 1)
            }

            check(renderedAnyContent) {
                "The imported TGS produced no visible pixels in any frame. The export was stopped before encoding to prevent an empty video or animation."
            }

            val encoded = File(workDir, "animation.${output.name.lowercase()}")
            val input = File(workDir, "frame-%06d.png").absolutePath
            val encoderCandidates = if (output == AnimationOutput.MP4) {
                val encoders = FFmpegKit.executeWithArguments(arrayOf("-hide_banner", "-encoders"))
                selectMp4EncoderCandidates(encoders.output.orEmpty(), ReturnCode.isSuccess(encoders.returnCode), options.mp4Codec)
            } else listOf(null)
            if (output == AnimationOutput.MP4 && options.mp4Codec == "h265") {
                check(encoderCandidates.isNotEmpty()) {
                    "H.265/HEVC was selected, but this FFmpeg runtime exposes no HEVC encoder (libx265 or hevc_mediacodec). H.264 remains available as a separate choice."
                }
            }
            val failures = mutableListOf<String>()
            var verified = false
            val webmVariants = if (output == AnimationOutput.WEBM && options.webmTargetBytes > 0) {
                listOf(
                    options.webmCrf to 1.0,
                    (options.webmCrf + 5).coerceAtMost(50) to 0.85,
                    (options.webmCrf + 10).coerceAtMost(50) to 0.70,
                    (options.webmCrf + 15).coerceAtMost(50) to 0.55,
                ).distinct()
            } else listOf(options.webmCrf to 1.0)

            // WebM target-size mode progressively trades bitrate, then resolution, and checks
            // the actual encoded byte count before accepting the file.
            for ((webmCrf, webmScale) in webmVariants) {
                if (verified) break
                for (codec in encoderCandidates) {
                    encoded.delete()
                    report(AnimationExportStage.ENCODING, maxOf(lastPercent, 55), frameCount)
                    val session = executeWithProgress(
                        command(output, fps, input, encoded.absolutePath, audioTracks, codec, options, duration, webmCrf, webmScale),
                        durationMs = (duration * 1000.0).toLong().coerceAtLeast(1L),
                    ) { mediaTimeMs ->
                        val fraction = (mediaTimeMs.toDouble() / (duration * 1000.0)).coerceIn(0.0, 1.0)
                        report(AnimationExportStage.ENCODING, 55 + (fraction * 32.0).toInt(), frameCount, encoded.length())
                    }
                    if (!ReturnCode.isSuccess(session.returnCode) || !encoded.isFile || encoded.length() == 0L) {
                        failures += "${codec ?: output.name} (CRF $webmCrf): " + session.output.orEmpty().takeLast(900)
                        continue
                    }
                    if (output == AnimationOutput.WEBM && options.webmTargetBytes > 0 && encoded.length() > options.webmTargetBytes) {
                        failures += "WebM size attempt: ${encoded.length()} bytes at CRF $webmCrf / scale $webmScale"
                        continue
                    }
                    try {
                        report(AnimationExportStage.VERIFYING, maxOf(lastPercent, 89), frameCount, encoded.length())
                        verifyOutput(encoded, output, expectsAlpha, frameCount, codec)
                        verified = true
                        break
                    } catch (failure: Throwable) {
                        failures += "${codec ?: output.name} validation: " + (failure.message ?: failure.javaClass.simpleName)
                    }
                }
            }
            check(verified) {
                if (output == AnimationOutput.WEBM && options.webmTargetBytes > 0) {
                    "Could not produce a verified WebM within the requested ${options.webmTargetBytes}-byte size limit. Increase the target size or lower FPS/resolution. " + failures.joinToString(" | ").takeLast(1800)
                } else "No playable ${output.name} output could be produced. " + failures.joinToString(" | ").takeLast(2400)
            }

            report(AnimationExportStage.SAVING, maxOf(lastPercent, 96), frameCount, encoded.length())
            context.contentResolver.openOutputStream(destination, "w")?.use { sink ->
                encoded.inputStream().use { source -> source.copyTo(sink) }
                sink.flush()
            } ?: error("Could not open the selected destination.")

            // Reopen the destination and validate the exact file saved through the document provider.
            val copied = File(workDir, "saved-output.${output.name.lowercase()}")
            context.contentResolver.openInputStream(destination)?.use { source ->
                copied.outputStream().use { sink -> source.copyTo(sink) }
            } ?: error("Could not reopen the exported file for verification.")
            check(copied.length() == encoded.length()) {
                "The saved ${output.name} file is incomplete: expected ${encoded.length()} bytes, found ${copied.length()}."
            }
            // The encoded temporary file has already passed the complete format/decode checks.
            // Verify the document-provider copy byte-for-byte instead of decoding every frame a
            // second time (the old duplicate GIF decode kept exports apparently frozen at 89%).
            check(sha256(copied) == sha256(encoded)) {
                "The saved ${output.name} file differs from the fully verified encoded output."
            }
            report(AnimationExportStage.COMPLETE, 100, frameCount, copied.length())
            AnimationExportResult(copied.length(), frameCount, width, height, fps)
        } finally {
            fallbackRenderer?.close()
            workDir.deleteRecursively()
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { value -> "%02x".format(value.toInt() and 0xff) }
    }

    private suspend fun executeWithProgress(
        arguments: Array<String>,
        durationMs: Long,
        onMediaTime: (Long) -> Unit,
    ): FFmpegSession = suspendCoroutine { continuation ->
        FFmpegKit.executeWithArgumentsAsync(
            arguments,
            { session -> continuation.resume(session) },
            null,
            { statistics -> onMediaTime(statistics.time.toLong().coerceIn(0L, durationMs)) },
        )
    }

    private fun verifyOutput(file: File, output: AnimationOutput, expectsAlpha: Boolean, frameCount: Int, mp4Codec: String? = null) {
        check(file.isFile && file.length() > 0L) { "Encoder did not create an output file." }
        when (output) {
            AnimationOutput.WEBP -> verifyAnimatedWebp(file, expectsAlpha, frameCount)
            AnimationOutput.GIF -> {
                verifyGifTransparency(file, expectsAlpha)
                verifyFrameCount(file, frameCount, "GIF")
            }
            AnimationOutput.WEBM -> {
                val probe = FFprobeKit.executeWithArguments(arrayOf(
                    "-v", "error", "-show_entries", "stream=codec_name,pix_fmt:stream_tags=alpha_mode",
                    "-of", "default=noprint_wrappers=1", file.absolutePath,
                ))
                val details = probe.output.orEmpty()
                check(ReturnCode.isSuccess(probe.returnCode) && details.contains("codec_name=vp9", ignoreCase = true)) {
                    "The WebM file could not be verified as VP9. " + details.takeLast(1200)
                }
                check(details.contains("alpha_mode=1", ignoreCase = true)) {
                    "The WebM encoder did not mark the VP9 stream as alpha-capable."
                }
                verifyFrameCount(file, frameCount, "WebM")
                if (expectsAlpha) verifyWebmDecodedAlpha(file)
            }
            AnimationOutput.MP4 -> {
                verifyMp4Container(file, mp4Codec)
                verifyFrameCount(file, frameCount, "MP4")
            }
        }
        verifyDecoded(file, output)
        verifyAndroidPlayback(file, output)
    }

    private fun verifyMp4Container(file: File, selectedEncoder: String? = null) {
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-v", "error",
            "-show_entries", "stream=codec_name,pix_fmt,width,height:format=format_name,duration",
            "-of", "default=noprint_wrappers=1",
            file.absolutePath,
        ))
        val details = probe.output.orEmpty()
        val codec = Regex("codec_name=([^\\r\\n]+)").find(details)?.groupValues?.getOrNull(1)
        val pixelFormat = Regex("pix_fmt=([^\\r\\n]+)").find(details)?.groupValues?.getOrNull(1)
        val container = Regex("format_name=([^\\r\\n]+)").find(details)?.groupValues?.getOrNull(1)
        val duration = Regex("duration=([0-9.]+)").find(details)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        val expectedCodec = when {
            selectedEncoder == "libx265" || selectedEncoder == "hevc_mediacodec" -> "hevc"
            selectedEncoder == "mpeg4" -> "mpeg4"
            else -> "h264"
        }
        check(ReturnCode.isSuccess(probe.returnCode) &&
            codec == expectedCodec &&
            pixelFormat == "yuv420p" &&
            container?.split(",")?.any { it == "mp4" || it == "mov" } == true &&
            duration != null && duration > 0.0
        ) {
            "MP4 stream is not a compatible, timed video (codec=$codec, pixel_format=$pixelFormat, container=$container, duration=$duration). " +
                details.takeLast(1200)
        }
    }

    /**
     * VP9's alpha_mode metadata alone is not proof that transparent pixels survived encoding.
     * Decode the saved WebM with libvpx and inspect its actual alpha plane.
     */
    private fun verifyWebmDecodedAlpha(file: File) {
        val alphaFile = File(file.parentFile, file.nameWithoutExtension + "-alpha-check.raw")
        try {
            val decode = FFmpegKit.executeWithArguments(arrayOf(
                "-v", "error", "-c:v", "libvpx-vp9", "-i", file.absolutePath,
                "-an", "-sn", "-vf", "alphaextract", "-f", "rawvideo", "-pix_fmt", "gray",
                alphaFile.absolutePath,
            ))
            check(ReturnCode.isSuccess(decode.returnCode) && alphaFile.isFile && alphaFile.length() > 0L) {
                "VP9 alpha plane could not be decoded. " + decode.output.orEmpty().takeLast(1000)
            }
            var hasTransparency = false
            alphaFile.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (!hasTransparency) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    for (index in 0 until count) {
                        if ((buffer[index].toInt() and 0xff) < 250) {
                            hasTransparency = true
                            break
                        }
                    }
                }
            }
            check(hasTransparency) { "VP9 stream declares alpha but decoded pixels are fully opaque." }
        } finally {
            alphaFile.delete()
        }
    }

    private fun verifyAnimatedWebp(file: File, requireAlpha: Boolean, expectedFrames: Int) {
        RandomAccessFile(file, "r").use { input ->
            require(input.length() >= 30L) { "Animated WebP output is too small." }
            val header = ByteArray(12)
            input.readFully(header)
            require(String(header, 0, 4, StandardCharsets.US_ASCII) == "RIFF" &&
                String(header, 8, 4, StandardCharsets.US_ASCII) == "WEBP") {
                "Output is not a valid RIFF/WebP file."
            }
            var animationFlag = false
            var alphaFlag = false
            var frameChunks = 0
            while (input.filePointer + 8L <= input.length()) {
                val nameBytes = ByteArray(4)
                val sizeBytes = ByteArray(4)
                input.readFully(nameBytes)
                input.readFully(sizeBytes)
                val name = String(nameBytes, StandardCharsets.US_ASCII)
                val size = (sizeBytes[0].toLong() and 0xffL) or
                    ((sizeBytes[1].toLong() and 0xffL) shl 8) or
                    ((sizeBytes[2].toLong() and 0xffL) shl 16) or
                    ((sizeBytes[3].toLong() and 0xffL) shl 24)
                val payloadStart = input.filePointer
                val next = payloadStart + size + (size and 1L)
                require(next <= input.length()) { "WebP chunk extends beyond the file." }
                when (name) {
                    "VP8X" -> if (size >= 1L) {
                        val flags = input.readUnsignedByte()
                        animationFlag = (flags and 0x02) != 0
                        alphaFlag = (flags and 0x10) != 0
                    }
                    "ANMF" -> frameChunks++
                }
                input.seek(next)
            }
            val minimumFrames = if (expectedFrames > 1) 2 else 1
            require(animationFlag && frameChunks >= minimumFrames) {
                "The WebP file is missing animation frames: expected at least $minimumFrames, found $frameChunks."
            }
            if (requireAlpha) require(alphaFlag) { "The WebP file lost the source alpha channel." }
        }
    }

    private fun Scene.videoOnly(): Scene {
        fun keepVideo(layer: ir.sina.tgsstudio.renderer.SceneLayer): ir.sina.tgsstudio.renderer.SceneLayer? {
            val children = layer.children.mapNotNull { keepVideo(it) }
            if (layer.videoPath == null && children.isEmpty()) return null
            return ir.sina.tgsstudio.renderer.SceneLayer(
                layer.ref, layer.name, layer.matrix, layer.opacity, emptyList(), children,
                layer.masks, layer.matte, layer.blendMode, null, layer.imageWidth, layer.imageHeight,
                layer.videoPath, layer.videoTimeUs,
            )
        }
        return Scene(width, height, layers.mapNotNull { keepVideo(it) }, emptySet())
    }

    private fun verifyGifTransparency(file: File, requireAlpha: Boolean) {
        if (!requireAlpha) return
        RandomAccessFile(file, "r").use { input ->
            var transparent = false
            while (input.filePointer + 4L <= input.length()) {
                val position = input.filePointer
                val first = input.readUnsignedByte()
                val second = input.readUnsignedByte()
                val third = input.readUnsignedByte()
                if (first == 0x21 && second == 0xF9 && third == 0x04) {
                    val flags = input.readUnsignedByte()
                    if ((flags and 0x01) != 0) transparent = true
                } else {
                    input.seek(position + 1L)
                }
            }
            check(transparent) { "The GIF output does not contain a transparent color index." }
        }
    }

    private fun hasTransparentPixels(bitmap: Bitmap): Boolean {
        val stepX = (bitmap.width / 128).coerceAtLeast(1)
        val stepY = (bitmap.height / 128).coerceAtLeast(1)
        for (y in 0 until bitmap.height step stepY) {
            for (x in 0 until bitmap.width step stepX) {
                if ((bitmap.getPixel(x, y) ushr 24) < 255) return true
            }
        }
        return false
    }

    private fun verifyFrameCount(file: File, expectedFrames: Int, format: String) {
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-v", "error", "-count_frames", "-select_streams", "v:0",
            "-show_entries", "stream=nb_read_frames", "-of", "default=noprint_wrappers=1", file.absolutePath,
        ))
        val count = Regex("nb_read_frames=(\\d+)").find(probe.output.orEmpty())?.groupValues?.getOrNull(1)?.toIntOrNull()
        check(ReturnCode.isSuccess(probe.returnCode) && count != null && count >= expectedFrames) {
            "$format frame verification failed: expected at least $expectedFrames, found ${count ?: "unknown"}."
        }
    }

    private fun verifyDecoded(file: File, output: AnimationOutput) {
        // FFmpeg 7.1's WebP demuxer is webp_pipe (single-image), not an animated-WebP
        // demuxer. The encoded ANIM/ANMF stream is validated structurally and by Android below.
        if (output == AnimationOutput.WEBP) return
        val verify = FFmpegKit.executeWithArguments(arrayOf("-v", "error", "-i", file.absolutePath, "-f", "null", "-"))
        check(ReturnCode.isSuccess(verify.returnCode)) {
            "The exported file failed its full decode check. " + verify.output.orEmpty().takeLast(1200)
        }
    }

    /** Decode the saved format with Android's own playback stack, not only FFmpeg's decoder. */
    private fun verifyAndroidPlayback(file: File, output: AnimationOutput) {
        when (output) {
            AnimationOutput.GIF -> {
                val movie = file.inputStream().use { Movie.decodeStream(it) }
                check(movie != null && movie.width() > 0 && movie.height() > 0 && movie.duration() > 0) {
                    "Android could not decode the animated GIF output."
                }
            }
            AnimationOutput.MP4, AnimationOutput.WEBM -> {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    val frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    check(frame != null) {
                        "Android could not decode the first video frame from the exported " + output.name + " file."
                    }
                    frame.recycle()
                } finally {
                    retriever.release()
                }
            }
            AnimationOutput.WEBP -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val drawable = ImageDecoder.decodeDrawable(ImageDecoder.createSource(file))
                    check(drawable is AnimatedImageDrawable && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0) {
                        "Android did not recognize the output as an animated WebP image."
                    }
                }
            }
        }
    }

    private fun renderFrame(
        scene: ir.sina.tgsstudio.renderer.Scene,
        width: Int,
        height: Int,
        background: Int?,
        documentWidth: Int,
        documentHeight: Int,
        contentResolver: ContentResolver? = null,
    ): Bitmap {
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(
            Density(1f),
            LayoutDirection.Ltr,
            Canvas(image),
            Size(width.toFloat(), height.toFloat()),
        ) {
            if (background != null) drawRect(Color(background), size = Size(width.toFloat(), height.toFloat()))
            scale(width.toFloat() / documentWidth.coerceAtLeast(1), height.toFloat() / documentHeight.coerceAtLeast(1), Offset.Zero) {
                drawScene(scene, contentResolver)
            }
        }
        return image.asAndroidBitmap()
    }

    private fun documentBackground(doc: LottieDocument): Int {
        val value = doc.root.string("bg")?.removePrefix("#")?.takeIf { it.matches(Regex("^[0-9A-Fa-f]{6}$")) }
        return runCatching { android.graphics.Color.parseColor("#${value ?: "000000"}") }.getOrDefault(android.graphics.Color.BLACK)
    }

    private fun readAudioTracks(doc: LottieDocument): List<AudioInput> {
        val assets = doc.root.arr("assets")?.items.orEmpty().filterIsInstance<ir.sina.tgsstudio.document.json.JsonObj>()
            .associateBy { it.string("id") }
        return doc.layers.filter { it.type == LayerType.AUDIO }.mapNotNull { layer ->
            val asset = assets[layer.refId] ?: return@mapNotNull null
            val path = asset.string("sinaAudioPath")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            AudioInput(
                path = path,
                delaySeconds = ((layer.startTime - doc.inPoint) / doc.frameRate.coerceAtLeast(1.0)).coerceAtLeast(0.0),
                trimStartSeconds = ((asset.double("sinaTrimStartSeconds") ?: 0.0) +
                    (layer.inPoint - layer.startTime - (layer.raw.double("sinaStartFrame") ?: (layer.inPoint - layer.startTime))).coerceAtLeast(0.0) /
                    doc.frameRate.coerceAtLeast(1.0)).coerceAtLeast(0.0),
                durationSeconds = minOf(
                    (asset.double("sinaDurationSeconds") ?: 0.0).coerceAtLeast(0.0),
                    ((layer.outPoint - layer.inPoint) / doc.frameRate.coerceAtLeast(1.0)).coerceAtLeast(0.0),
                ),
            )
        }.filter { File(it.path).isFile }
    }

    private fun command(
        output: AnimationOutput,
        fps: Int,
        input: String,
        destination: String,
        audioTracks: List<AudioInput>,
        mp4Codec: String? = null,
        settings: AnimationExportSettings = AnimationExportSettings(),
        durationSeconds: Double = 1.0,
        webmCrf: Int = settings.webmCrf,
        webmScale: Double = 1.0,
    ): Array<String> {
        val common = arrayListOf("-hide_banner", "-y", "-framerate", fps.toString(), "-start_number", "0", "-i", input)
        val audioEnabled = output in setOf(AnimationOutput.MP4, AnimationOutput.WEBM) && audioTracks.isNotEmpty()
        if (audioEnabled) {
            audioTracks.forEach { track ->
                common += listOf("-ss", track.trimStartSeconds.toString())
                if (track.durationSeconds > 0.0) common += listOf("-t", track.durationSeconds.toString())
                common += listOf("-i", track.path)
            }
            val filters = audioTracks.mapIndexed { index, track ->
                val delay = (track.delaySeconds * 1000.0).roundToInt().coerceAtLeast(0)
                "[" + (index + 1) + ":a]adelay=" + delay + "|" + delay + "[a" + index + "]"
            }.toMutableList()
            val inputs = audioTracks.indices.joinToString("") { "[a$it]" }
            filters += inputs + "amix=inputs=" + audioTracks.size + ":duration=longest:dropout_transition=0,apad[aout]"
            common += listOf("-filter_complex", filters.joinToString(";"), "-map", "0:v:0", "-map", "[aout]", "-shortest")
        } else {
            common += "-an"
        }
        when (output) {
            AnimationOutput.MP4 -> {
                val codec = mp4Codec ?: error("An MP4 encoder was not selected.")
                common += listOf("-c:v", codec, "-pix_fmt", "yuv420p", "-r", fps.toString())
                common += listOf("-vf", "format=yuv420p", "-fps_mode", "cfr")
                common += mp4QualityArguments(codec, settings.mp4Crf)
                if (codec == "libx265" || codec == "hevc_mediacodec") {
                    common += listOf("-tag:v", "hvc1")
                } else if (codec != "mpeg4") common += listOf("-tag:v", "avc1")
                if (audioEnabled) common += listOf("-c:a", "aac", "-b:a", "192k")
                common += listOf(
                    "-video_track_timescale", "90000",
                    "-avoid_negative_ts", "make_zero",
                    "-movflags", "+faststart", "-f", "mp4", destination,
                )
            }
            AnimationOutput.GIF -> common += listOf(
                "-filter_complex",
                "[0:v]split[base][paletteSource];[paletteSource]palettegen=max_colors=${settings.gifColors.coerceIn(16, 256)}:reserve_transparent=1:transparency_color=ffffff[palette];[base][palette]paletteuse=alpha_threshold=128",
                "-loop", "0", "-f", "gif", destination,
            )
            AnimationOutput.WEBM -> {
                common += listOf(
                    "-c:v", "libvpx-vp9", "-pix_fmt", "yuva420p", "-auto-alt-ref", "0",
                    "-crf", webmCrf.coerceIn(10, 50).toString(), "-deadline", "good", "-cpu-used", "4",
                    "-metadata:s:v:0", "alpha_mode=1",
                )
                if (settings.webmTargetBytes > 0) {
                    val audioReserve = if (audioEnabled) 64000.0 else 0.0
                    val targetBitrate = ((settings.webmTargetBytes * 8.0 / durationSeconds.coerceAtLeast(0.1)) * 0.86 - audioReserve)
                        .toInt().coerceAtLeast(16000)
                    common += listOf("-b:v", targetBitrate.toString(), "-maxrate", (targetBitrate * 1.15).toInt().toString(),
                        "-bufsize", (targetBitrate * 2).toInt().toString())
                }
                if (settings.webmTargetBytes <= 0) common += listOf("-b:v", "0")
                if (webmScale < 0.999) {
                    val scale = webmScale.coerceIn(0.35, 1.0)
                    common += listOf("-vf", "scale=trunc(iw*$scale/2)*2:trunc(ih*$scale/2)*2")
                }
                if (audioEnabled) common += listOf("-c:a", "libopus", "-b:a", "48k")
                common += listOf("-f", "webm", destination)
            }
            AnimationOutput.WEBP -> common += listOf(
                "-c:v", "libwebp_anim", "-pix_fmt", "yuva420p",
                "-lossless", "0", "-quality", settings.webpQuality.coerceIn(1, 100).toString(),
                "-compression_level", "4", "-loop", "0", "-f", "webp", destination,
            )
        }
        return common.toTypedArray()
    }
}
