package ir.sina.tgsstudio.ui

import android.content.Context
import android.net.Uri
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.Base64
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

internal data class ImportedVideo(
    val path: String,
    val width: Int,
    val height: Int,
    val durationUs: Long,
    val posterBase64: String,
    val hasAudio: Boolean,
)

internal data class ImportedAudio(val path: String, val durationUs: Long)

internal object MediaFileImporter {
    private const val MAX_MEDIA_BYTES = 256L * 1024L * 1024L

    suspend fun video(context: Context, uri: Uri, name: String): ImportedVideo = withContext(Dispatchers.IO) {
        val file = copyToPrivateStorage(context, uri, name, setOf("mp4", "webm"))
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val durationUs = (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) * 1000L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            require(durationUs > 0L && width > 0 && height > 0) { "Video metadata could not be read on this device." }
            val poster = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: error("Could not decode the first video frame.")
            val bytes = java.io.ByteArrayOutputStream().use { out ->
                check(poster.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Could not create the video poster." }
                out.toByteArray()
            }
            val audioProbe = FFprobeKit.executeWithArguments(arrayOf(
                "-v", "error", "-select_streams", "a:0", "-show_entries", "stream=codec_type",
                "-of", "csv=p=0", file.absolutePath,
            ))
            ImportedVideo(file.absolutePath, width, height, durationUs, Base64.encodeToString(bytes, Base64.NO_WRAP),
                ReturnCode.isSuccess(audioProbe.returnCode) && audioProbe.output.orEmpty().isNotBlank())
        } catch (error: Throwable) {
            file.delete()
            throw error
        } finally {
            runCatching { retriever.release() }
        }
    }

    suspend fun audio(context: Context, uri: Uri, name: String): ImportedAudio = withContext(Dispatchers.IO) {
        val file = copyToPrivateStorage(context, uri, name, setOf("mp3"))
        val probe = FFprobeKit.executeWithArguments(arrayOf(
            "-v", "error", "-show_entries", "format=duration",
            "-of", "default=noprint_wrappers=1:nokey=1", file.absolutePath,
        ))
        val seconds = probe.output.orEmpty().trim().toDoubleOrNull()
        if (!ReturnCode.isSuccess(probe.returnCode) || seconds == null || !seconds.isFinite() || seconds <= 0.0) {
            file.delete()
            error("MP3 duration could not be verified.")
        }
        ImportedAudio(file.absolutePath, (seconds * 1_000_000.0).toLong())
    }

    private fun copyToPrivateStorage(context: Context, uri: Uri, name: String, allowed: Set<String>): File {
        val extension = name.substringAfterLast('.', "").lowercase()
        require(extension in allowed) { "Unsupported media extension: $extension" }
        val directory = File(context.filesDir, "media").apply { mkdirs() }
        val target = File(directory, "media_" + UUID.randomUUID().toString() + ".$extension")
        try {
            val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the selected media file.")
            input.use { source ->
                FileOutputStream(target).use { sink ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_MEDIA_BYTES) { "Media file exceeds the 256 MB import limit." }
                        sink.write(buffer, 0, count)
                    }
                }
            }
            require(target.length() > 0L) { "Selected media file is empty." }
            return target
        } catch (error: Throwable) {
            target.delete()
            throw error
        }
    }
}
