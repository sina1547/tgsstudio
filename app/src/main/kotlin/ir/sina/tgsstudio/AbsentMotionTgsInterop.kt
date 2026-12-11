package ir.sina.tgsstudio

import ir.sina.tgsstudio.parser.TgsCodec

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
        val stats = document.stats()
        val xml = AlightMotionXmlExporter.export(document)
        require(xml.isNotEmpty() && xml.size <= MAX_PROJECT_XML_BYTES) {
            "Converted project XML exceeds the 32 MB import limit."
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
        val tgs = TgsCodec.writeTgs(converted.document)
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
