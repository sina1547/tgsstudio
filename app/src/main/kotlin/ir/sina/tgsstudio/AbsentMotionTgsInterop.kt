package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.export.Severity
import ir.sina.tgsstudio.export.Validator
import ir.sina.tgsstudio.editor.TgsPrepare
import ir.sina.tgsstudio.document.LayerType
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneLayer

/**
 * Narrow, UI-free bridge between Telegram TGS/Lottie documents and AbsentMotion's
 * project XML. The host app owns the editing experience; this adapter only converts
 * document data in either direction.
 */
object AbsentMotionTgsInterop {
    const val MAX_TGS_BYTES = 64 * 1024 * 1024
    const val MAX_PROJECT_XML_BYTES = 32 * 1024 * 1024

    data class ImportResult(
        val projectXml: ByteArray,
        val importedLayers: Int,
        val skippedLayers: Int,
        val skippedEffects: Int,
        val skippedMedia: Int,
        val unknownLayerTypes: Int,
    )

    data class ExportResult(
        val tgsBytes: ByteArray,
        val importedLayers: Int,
        val skippedLayers: Int,
        val skippedEffects: Int,
        val skippedMedia: Int,
        val fontWarnings: List<String>,
    )

    /**
     * Convert a Telegram TGS (gzip Lottie JSON) into the XML project format
     * understood by AbsentMotion's normal project importer.
     */
    fun toAbsentMotionProject(tgsBytes: ByteArray, fallbackName: String = "Telegram Sticker"): ImportResult {
        require(tgsBytes.isNotEmpty() && tgsBytes.size <= MAX_TGS_BYTES) {
            "TGS file must be between 1 byte and 64 MB."
        }
        val document = TgsCodec.read(tgsBytes)
        if (document.name.isNullOrBlank()) document.name = fallbackName.ifBlank { "Telegram Sticker" }
        val unsupportedImages = document.layers.filter { it.type == LayerType.IMAGE }
        require(unsupportedImages.isEmpty()) {
            "This TGS contains image layers that cannot be represented as editable AbsentMotion layers."
        }
        val stats = document.stats()
        val xml = AlightMotionXmlExporter.export(document)
        require(xml.isNotEmpty() && xml.size <= MAX_PROJECT_XML_BYTES) {
            "Converted project XML exceeds the 32 MB import limit."
        }
        // Do not hand the host app an apparently successful project if the XML bridge
        // silently lost layers or converted all visible vector content into empty scenes.
        val roundTrip = AlightMotionXmlImporter.parse(xml, document.name ?: fallbackName)
        require(roundTrip.importedLayers == document.layers.size && roundTrip.skippedLayers == 0) {
            "TGS import could not preserve every layer (source: ${document.layers.size}, imported: ${roundTrip.importedLayers}, skipped: ${roundTrip.skippedLayers})."
        }
        fun SceneLayer.hasDrawableContent(): Boolean {
            if (opacity <= 1e-8) return false
            val paintedGeometry = items.any { item ->
                item.paint.opacity > 1e-8 && item.contours.any { it.segments.isNotEmpty() }
            }
            return paintedGeometry || imageData != null || imagePath != null || videoPath != null ||
                text != null || children.any { it.hasDrawableContent() } ||
                matte?.layer?.hasDrawableContent() == true
        }
        val sourceScene = SceneBuilder(document).build(document.inPoint)
        val importedScene = SceneBuilder(roundTrip.document).build(roundTrip.document.inPoint)
        val sourceDrawableLayers = sourceScene.layers.count { it.hasDrawableContent() }
        val importedDrawableLayers = importedScene.layers.count { it.hasDrawableContent() }
        require(sourceDrawableLayers == 0 || importedDrawableLayers >= sourceDrawableLayers) {
            "TGS import lost visible vector layers (source: $sourceDrawableLayers, converted: $importedDrawableLayers); refusing to open an incomplete canvas."
        }
        return ImportResult(
            projectXml = xml,
            importedLayers = stats.layers,
            skippedLayers = stats.unknownLayerTypes,
            skippedEffects = 0,
            skippedMedia = 0,
            unknownLayerTypes = stats.unknownLayerTypes,
        )
    }

    /**
     * Convert an AbsentMotion scene XML document into a Telegram-compatible TGS file.
     * The same Alight Motion XML adapter used by TGS Studio performs the conversion;
     * no TGS Studio editor UI is created or launched.
     */
    fun fromAbsentMotionProject(projectXml: ByteArray, fallbackName: String = "AbsentMotion"): ExportResult {
        require(projectXml.isNotEmpty() && projectXml.size <= MAX_PROJECT_XML_BYTES) {
            "Project XML must be between 1 byte and 32 MB."
        }
        val converted = AlightMotionXmlImporter.parse(projectXml, fallbackName)
        require(converted.importedLayers > 0) { "No supported vector or animation layers were found to export." }
        require(converted.skippedLayers == 0 && converted.skippedEffects == 0 && converted.skippedMedia == 0) {
            "TGS export would omit unsupported content (layers: ${converted.skippedLayers}, effects: ${converted.skippedEffects}, media: ${converted.skippedMedia})."
        }
        val (prepared, _) = TgsPrepare.telegramExport(converted.document)
        // Encode once, then validate the exact bytes that will be returned to the host app.
        val tgs = TgsCodec.writeTgs(prepared)
        val issues = Validator.validate(prepared, asExported = false, encodedSize = tgs.size)
        val errors = issues.filter { it.severity == Severity.ERROR }
        val reasons = errors.groupBy { it.code }.map { (code, grouped) ->
            val details = grouped.map { it.detail }.filter { it.isNotBlank() }.distinct()
            when (code) {
                "prohibited" -> "Telegram does not support ${details.joinToString(", ")}"
                "canvas_size" -> "Canvas must be 512×512 (found ${details.firstOrNull() ?: "unknown size"})"
                "duration" -> "Animation must be no longer than 3 seconds (found ${details.firstOrNull() ?: "unknown duration"})"
                "frame_rate" -> "Frame rate must be 60 fps (found ${details.firstOrNull() ?: "unknown frame rate"})"
                "canvas_bounds" -> "Visible artwork extends outside the 512×512 canvas (${details.firstOrNull() ?: "unknown bounds"})"
                "file_size" -> "Compressed TGS exceeds Telegram's 64 KB limit (${details.firstOrNull() ?: "unknown size"})"
                else -> code.replace('_', ' ') + details.firstOrNull()?.let { ": $it" }.orEmpty()
            }
        }
        require(errors.isEmpty()) {
            "Telegram TGS export blocked: ${reasons.joinToString("; ")}."
        }
        require(tgs.isNotEmpty() && tgs.size <= MAX_TGS_BYTES) { "Generated TGS exceeds the 64 MB export limit." }
        return ExportResult(
            tgsBytes = tgs,
            importedLayers = converted.importedLayers,
            skippedLayers = converted.skippedLayers,
            skippedEffects = converted.skippedEffects,
            skippedMedia = converted.skippedMedia,
            fontWarnings = converted.fontWarnings,
        )
    }
}
