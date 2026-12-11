package ir.sina.tgsstudio.ui

import android.app.Activity
import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.util.Base64
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.InputStream
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import ir.sina.tgsstudio.data.ProjectStore
import ir.sina.tgsstudio.embedExternalImageAssets
import ir.sina.tgsstudio.data.AppPrefs
import ir.sina.tgsstudio.document.LayerRef
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.renderer.Bezier
import ir.sina.tgsstudio.renderer.SceneBuilder
import ir.sina.tgsstudio.renderer.SceneLayer
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.ShapeRef
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.editor.PathOps
import ir.sina.tgsstudio.editor.PropWrite
import ir.sina.tgsstudio.editor.Spaces
import ir.sina.tgsstudio.editor.SvgImport
import ir.sina.tgsstudio.editor.Creator
import ir.sina.tgsstudio.editor.RasterFrameAsset
import ir.sina.tgsstudio.export.Exporter
import ir.sina.tgsstudio.export.Validator
import ir.sina.tgsstudio.export.Severity
import ir.sina.tgsstudio.parser.TgsCodec
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

private const val MAX_SVG_IMPORT_CHARS = 8 * 1024 * 1024

private data class SvgPathReplacementChoice(val label: String, val geometry: JsonObj)

private fun parseSvgPathReplacementChoices(svg: String): List<SvgPathReplacementChoice> =
    SvgImport.parse(svg).groups.flatMap { group ->
        val groupName = group.string("nm")?.takeIf { it.isNotBlank() } ?: "SVG"
        group.arr("it")?.items.orEmpty().mapNotNull { item ->
            val shape = item as? JsonObj ?: return@mapNotNull null
            if (shape.string("ty") != "sh") return@mapNotNull null
            val geometry = shape.obj("ks") ?: return@mapNotNull null
            val pathName = shape.string("nm")?.takeIf { it.isNotBlank() } ?: "Path"
            SvgPathReplacementChoice("$groupName / $pathName", geometry)
        }
    }

private fun describeMediaFailure(error: Throwable): String {
    val causes = generateSequence(error) { it.cause }.take(6).toList()
    return causes.joinToString(" <- ") { cause ->
        cause::class.java.simpleName + cause.message?.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()
    }.take(1200)
}
private fun mediaDisplayName(context: Context, uri: android.net.Uri, mime: String): String {
    val queried = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()
    val raw = queried ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Media"
    if (raw.contains('.')) return raw
    val extension = when (mime) {
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "video/mp4" -> "mp4"
        "video/webm" -> "webm"
        "audio/mpeg" -> "mp3"
        else -> ""
    }
    return if (extension.isEmpty()) raw else "$raw.$extension"
}

private fun readBoundedBytes(input: InputStream, maxBytes: Int): ByteArray {
    val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        total += count
        require(total <= maxBytes.toLong()) { "Imported file exceeds the " + (maxBytes / (1024 * 1024)) + " MB import limit." }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private suspend fun readRasterFrame(context: Context, uri: android.net.Uri): RasterFrameAsset {
    val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
    val name = mediaDisplayName(context, uri, mime)
    val bytes = withContext(Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, 32 * 1024 * 1024) } ?: error("Could not read PNG sequence frame.")
    }
    require(bytes.size <= 32 * 1024 * 1024) { "PNG sequence frame exceeds the 32 MB import limit." }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid PNG sequence frame: $name" }
    return RasterFrameAsset(name, "image/png", bounds.outWidth, bounds.outHeight, Base64.encodeToString(bytes, Base64.NO_WRAP), 1)
}

private fun naturalCompare(left: String, right: String): Int {
    val partsA = Regex("\\d+|\\D+").findAll(left).map { it.value }.toList()
    val partsB = Regex("\\d+|\\D+").findAll(right).map { it.value }.toList()
    for (i in 0 until minOf(partsA.size, partsB.size)) {
        val a = partsA[i]; val b = partsB[i]
        val numericA = a.all(Char::isDigit); val numericB = b.all(Char::isDigit)
        val result = if (numericA && numericB) {
            a.trimStart('0').ifEmpty { "0" }.length.compareTo(b.trimStart('0').ifEmpty { "0" }.length).takeIf { it != 0 }
                ?: a.trimStart('0').ifEmpty { "0" }.compareTo(b.trimStart('0').ifEmpty { "0" })
        } else a.compareTo(b, ignoreCase = true)
        if (result != 0) return result
    }
    return partsA.size.compareTo(partsB.size)
}

@Composable
fun EditorScreen(state: EditorState, store: ProjectStore, lang: Lang, onExit: () -> Unit) {
    // Resolve localized status strings in the Composable scope; callbacks below are not Composable.
    val noEditableTextMessage = tr("The selected layer has no editable text content.", "این لایه متن قابل‌تبدیل ندارد.")
    val conversionSuccessMessage = tr("Text converted to editable vector shapes. Undo is available.", "متن به شکل‌های برداری قابل‌ویرایش تبدیل شد. بازگشت در دسترس است.")
    val conversionFailedMessage = tr("Text conversion failed; the original text layer was kept.", "تبدیل متن انجام نشد؛ لایهٔ متن اصلی حفظ شد.")
    val context = LocalContext.current
    val activity = remember(context) {
        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()
    }
    val decorView = activity?.window?.decorView
    val immersiveFlags = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
        View.SYSTEM_UI_FLAG_FULLSCREEN or
        View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    DisposableEffect(decorView) {
        val previousFlags = decorView?.systemUiVisibility ?: 0
        decorView?.systemUiVisibility = immersiveFlags
        onDispose { decorView?.systemUiVisibility = previousFlags }
    }
    SideEffect {
        state.isFa = lang == Lang.FA
        decorView?.systemUiVisibility = immersiveFlags
    }
    val doc = state.session.doc
    val exportScope = rememberCoroutineScope()
    var showExport by remember { mutableStateOf(false) }
    var showMediaChooser by remember { mutableStateOf(false) }
    var exportProgress by remember { mutableStateOf<AnimationExportProgress?>(null) }
    var exportError by remember { mutableStateOf<String?>(null) }
    val clipboardManager = LocalClipboardManager.current
    var exportFileName by remember { mutableStateOf("") }
    var showText by remember { mutableStateOf(false) }
    var showRename by remember { mutableStateOf(false) }
    var showLeave by remember { mutableStateOf(false) }
    var showCanvasSize by remember { mutableStateOf(false) }
    var showFontSettings by remember { mutableStateOf(false) }
    val uiPrefs = remember(context) { AppPrefs(context) }
    var uiFontScale by remember { mutableStateOf(uiPrefs.uiFontScale) }
    var uiFontFamily by remember { mutableStateOf(uiPrefs.uiFontFamily) }
    var menu by remember { mutableStateOf(false) }
    var pendingSelectedLayer by remember { mutableStateOf<LayerRef?>(null) }
    var pendingImportParent by remember { mutableStateOf<ir.sina.tgsstudio.editor.Target?>(null) }
    var editingTextTarget by remember { mutableStateOf<ir.sina.tgsstudio.editor.ShapeTarget?>(null) }
    var editingLiveTextLayer by remember { mutableStateOf<LayerTarget?>(null) }
    var pendingAnimationSettings by remember { mutableStateOf(AnimationExportSettings()) }
    var svgPathReplaceTarget by remember { mutableStateOf<ShapeRef?>(null) }
    var svgPathReplaceChoices by remember { mutableStateOf<List<SvgPathReplacementChoice>>(emptyList()) }
    var svgPathReplaceSelection by remember { mutableStateOf<Set<Int>>(emptySet()) }

    fun save() {
        if (state.toolSettingsOpen) state.confirmToolSettings()
        runCatching { store.save(state.projectId, doc, renderThumbnail(doc, contentResolver = context.contentResolver)) }
            .onSuccess { state.markSaved(); state.message = if (lang == Lang.FA) "ذخیره شد" else "Saved" }
            .onFailure { state.message = if (lang == Lang.FA) "ذخیره نشد" else "Couldn't save" }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (state.toolSettingsOpen) state.confirmToolSettings()
        if (state.dirty) runCatching { store.save(state.projectId, doc, renderThumbnail(doc, contentResolver = context.contentResolver)); state.markSaved() }
    }

    fun writeExport(uri: android.net.Uri?, kind: ExportKind) {
        val selectedLayer = pendingSelectedLayer
        val selectedAnimationSettings = pendingAnimationSettings
        pendingSelectedLayer = null
        if (uri == null) return
        if (kind.animated) {
            val snapshot = LottieDocument(doc.root.deepCopy() as JsonObj)
            val output = when (kind) {
                ExportKind.MP4 -> AnimationOutput.MP4
                ExportKind.GIF -> AnimationOutput.GIF
                ExportKind.WEBM -> AnimationOutput.WEBM
                ExportKind.WEBP -> AnimationOutput.WEBP
                else -> error("Not an animation format")
            }
            exportScope.launch {
                exportError = null
                exportProgress = AnimationExportProgress(AnimationExportStage.RENDERING, 0, 0, 1, doc.width, doc.height, doc.frameRate.toInt().coerceAtLeast(1), output)
                runCatching {
                    AnimationExporter.export(context, snapshot, output, uri, selectedAnimationSettings) { progress -> exportProgress = progress }
                }.onSuccess { result ->
                    exportProgress = null
                    Toast.makeText(context, if (lang == Lang.FA) "خروجی ${kind.ext.uppercase()} ذخیره شد · ${result.frames} فریم" else "${kind.ext.uppercase()} exported · ${result.frames} frames", Toast.LENGTH_LONG).show()
                }.onFailure { error ->
                    exportProgress = null
                    exportError = describeMediaFailure(error)
                }
            }
            return
        }
        exportScope.launch {
            val exportResult = runCatching {
                val bytes = withContext(Dispatchers.IO) {
                    val exportDoc = if (kind == ExportKind.JSON) {
                        embedExternalImageAssets(context, doc)
                    } else doc
                    val output = if (selectedLayer == null) {
                        when (kind) {
                            ExportKind.TGS -> Exporter.tgs(exportDoc)
                            ExportKind.JSON -> Exporter.lottieJson(exportDoc).toByteArray(Charsets.UTF_8)
                            ExportKind.SVG -> Exporter.svgFrame(exportDoc, state.frame).toByteArray(Charsets.UTF_8)
                            else -> error("Unsupported still-image export")
                        }
                    } else {
                        when (kind) {
                            ExportKind.TGS -> Exporter.tgsLayer(exportDoc, selectedLayer)
                            ExportKind.JSON -> Exporter.lottieJsonLayer(exportDoc, selectedLayer).toByteArray(Charsets.UTF_8)
                            ExportKind.SVG -> Exporter.svgLayerFrame(exportDoc, state.frame, selectedLayer).toByteArray(Charsets.UTF_8)
                            else -> error("Unsupported selected-layer export")
                        }
                    }
                    if (kind == ExportKind.TGS) {
                        check(TgsCodec.isGzip(output)) { "The generated TGS file is not gzip-compressed." }
                        val roundTrip = TgsCodec.read(output)
                        val errors = Validator.validate(roundTrip, asExported = false).filter { it.severity == Severity.ERROR }
                        check(errors.isEmpty()) { "TGS validation failed: " + errors.joinToString { it.code + if (it.detail.isBlank()) "" else " (${it.detail})" } }
                    }
                    output
                }
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("no stream")
                }
            }
            exportResult.onFailure { exportError = describeMediaFailure(it) }
            val ok = exportResult.isSuccess
            Toast.makeText(context, if (ok) (if (lang == Lang.FA) "خروجی ${kind.ext.uppercase()} ذخیره شد" else "${kind.ext.uppercase()} exported") else (if (lang == Lang.FA) "خروجی ناموفق بود" else "Export failed"), Toast.LENGTH_SHORT).show()
        }
    }
    val tgsExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.TGS.mime)) { writeExport(it, ExportKind.TGS) }
    val jsonExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.JSON.mime)) { writeExport(it, ExportKind.JSON) }
    val svgExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.SVG.mime)) { writeExport(it, ExportKind.SVG) }
    val mp4ExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.MP4.mime)) { writeExport(it, ExportKind.MP4) }
    val gifExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.GIF.mime)) { writeExport(it, ExportKind.GIF) }
    val webmExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.WEBM.mime)) { writeExport(it, ExportKind.WEBM) }
    val webpExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportKind.WEBP.mime)) { writeExport(it, ExportKind.WEBP) }
    fun clearSvgPathReplacement() {
        svgPathReplaceTarget = null
        svgPathReplaceChoices = emptyList()
        svgPathReplaceSelection = emptySet()
    }
    fun applySvgPathReplacement(target: ShapeRef, choices: List<SvgPathReplacementChoice>) {
        val selected = choices.filterIndexed { index, _ -> index in svgPathReplaceSelection }
        val ok = selected.isNotEmpty() && state.act {
            replacePathGeometries(target, selected.map { it.label to it.geometry })
        }
        state.message = if (ok) {
            if (lang == Lang.FA) "${selected.size} مسیر SVG جایگزین شد؛ ظاهر و تبدیل‌های مقصد حفظ شدند."
            else "${selected.size} SVG path(s) replaced; destination appearance and transforms were preserved."
        } else if (lang == Lang.FA) "هیچ مسیری انتخاب نشده یا جایگزینی انجام نشد." else "Select at least one path; replacement failed."
        clearSvgPathReplacement()
    }
    val svgPathReplacePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = svgPathReplaceTarget
        if (uri == null || target == null) {
            svgPathReplaceTarget = null
        } else {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, 16 * 1024 * 1024) } ?: error("no stream")
                parseSvgPathReplacementChoices(bytes.toString(Charsets.UTF_8))
            }.onSuccess { choices ->
                when {
                    choices.isEmpty() -> {
                        state.message = if (lang == Lang.FA) "هیچ Path قابل ویرایشی در فایل SVG پیدا نشد." else "No editable paths were found in this SVG."
                        svgPathReplaceTarget = null
                    }
                    choices.size == 1 -> {
                        svgPathReplaceChoices = choices
                        svgPathReplaceSelection = setOf(0)
                        applySvgPathReplacement(target, choices)
                    }
                    else -> {
                        svgPathReplaceChoices = choices
                        svgPathReplaceSelection = choices.indices.toSet()
                    }
                }
            }.onFailure { error ->
                state.message = (if (lang == Lang.FA) "خواندن فایل SVG ناموفق بود: " else "Could not read SVG: ") + (error.message ?: "")
                svgPathReplaceTarget = null
            }
        }
    }
    fun launchExport(kind: ExportKind, selectedLayer: LayerRef? = null, settings: AnimationExportSettings = AnimationExportSettings()) {
        pendingSelectedLayer = selectedLayer
        pendingAnimationSettings = settings
        val layerName = selectedLayer?.let { state.session.index.layerRaw(it)?.string("nm")?.takeIf(String::isNotBlank) }
        val suffix = if (selectedLayer == null) "" else "_" + (layerName ?: "Layer")
        val name = state.projectName + suffix + "." + kind.ext
        exportFileName = name
        when (kind) {
            ExportKind.TGS -> tgsExportLauncher.launch(name)
            ExportKind.JSON -> jsonExportLauncher.launch(name)
            ExportKind.SVG -> svgExportLauncher.launch(name)
            ExportKind.MP4 -> mp4ExportLauncher.launch(name)
            ExportKind.GIF -> gifExportLauncher.launch(name)
            ExportKind.WEBM -> webmExportLauncher.launch(name)
            ExportKind.WEBP -> webpExportLauncher.launch(name)
        }
    }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            var target: java.io.File? = null
            runCatching {
                val fontsDir = java.io.File(context.filesDir, "fonts").apply { mkdirs() }
                val pickedName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                } ?: uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
                val ext = pickedName.substringAfterLast('.', "").lowercase()
                require(ext == "ttf" || ext == "otf") { "Only TTF and OTF font files are supported." }
                val safeBaseName = pickedName.substringBeforeLast('.')
                    .replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().take(64).ifBlank { "Imported font" }
                target = java.io.File(fontsDir, "${safeBaseName}-${System.currentTimeMillis()}.${ext}")
                context.contentResolver.openInputStream(uri)?.use { input -> target!!.outputStream().use(input::copyTo) } ?: error("no font stream")
                android.graphics.Typeface.createFromFile(target!!)
                state.persistImportedFontPath(target!!.absolutePath)
                state.message = if (lang == Lang.FA) "فونت وارد شد و ذخیره شد" else "Font imported and saved"
            }.onFailure {
                target?.delete()
                state.message = (if (lang == Lang.FA) "وارد کردن فونت ناموفق بود: " else "Font import failed: ") + (it.message ?: "")
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<android.net.Uri> ->
        if (uris.isEmpty()) pendingImportParent = null
        if (uris.isNotEmpty()) exportScope.launch {
            var svgImported = 0
            var tgsImported = 0
            var imageImported = 0
            var videoImported = 0
            var audioImported = 0
            var sequenceImported = 0
            var failed = 0
            val failureDetails = mutableListOf<String>()
            val isPngSequence = uris.size > 1 && uris.all { uri ->
                val name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
                name.endsWith(".png", true) || context.contentResolver.getType(uri).orEmpty().equals("image/png", true)
            }
            if (isPngSequence) {
                runCatching {
                    val frames = uris.map { readRasterFrame(context, it) }.sortedWith { a, b -> naturalCompare(a.name, b.name) }
                    state.act { addImageSequence("PNG Sequence", frames) } ?: error("Could not create PNG sequence layer")
                    sequenceImported++
                }.onFailure { failed++; failureDetails += describeMediaFailure(it) }
            } else {
            uris.forEach { uri ->
                val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                val name = mediaDisplayName(context, uri, mime)
                runCatching {
                    when {
                        name.endsWith(".svg", true) || mime.contains("svg") -> {
                            val svgText = withContext(Dispatchers.IO) {
                                context.contentResolver.openInputStream(uri)?.use { input -> readBoundedBytes(input, 8 * 1024 * 1024).toString(Charsets.UTF_8) } ?: error("no stream")
                            }
                            val result = state.act { addSvg(svgText, pendingImportParent) }
                            if (result == null || result.groups.isEmpty()) error("No supported vector paths in SVG")
                            svgImported++
                        }
                        name.endsWith(".mp4", true) || name.endsWith(".webm", true) || mime == "video/mp4" || mime == "video/webm" -> {
                            val imported = MediaFileImporter.video(context, uri, name)
                            state.act { addVideoAsset(name, imported.path, imported.width, imported.height, imported.posterBase64, imported.durationUs) }
                                ?: error("Could not add video layer")
                            if (imported.hasAudio) {
                                state.act { addAudioTrack(name.substringBeforeLast('.', name) + " · Audio", imported.path, imported.durationUs) }
                                    ?: error("Could not add the video's audio track")
                                audioImported++
                            }
                            videoImported++
                        }
                        name.endsWith(".mp3", true) || mime == "audio/mpeg" -> {
                            val imported = MediaFileImporter.audio(context, uri, name)
                            state.act { addAudioTrack(name, imported.path, imported.durationUs) } ?: error("Could not add audio track")
                            audioImported++
                        }
                        name.endsWith(".gif", true) || name.endsWith(".webp", true) -> {
                            val importedFrames = MediaFileImporter.animatedImage(context, uri, name)
                            if (importedFrames.size > 1) {
                                val frames = importedFrames.map { frame ->
                                    RasterFrameAsset(frame.name, "image/png", frame.width, frame.height, frame.base64,
                                        (frame.durationUs * doc.frameRate / 1_000_000.0).toInt().coerceAtLeast(1))
                                }
                                state.act { addImageSequence(name, frames) } ?: error("Could not add animated image sequence")
                                sequenceImported++
                            } else if (importedFrames.size == 1) {
                                val frame = importedFrames.single()
                                state.act { addImageAsset(name, "image/png", frame.width, frame.height, frame.base64) }
                                    ?: error("Could not add animated image frame")
                                imageImported++
                            } else if (name.endsWith(".webp", true)) {
                                val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, 32 * 1024 * 1024) } ?: error("no stream") }
                                require(bytes.size <= 32 * 1024 * 1024) { "Image is larger than the 32 MB import limit." }
                                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                                require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid WebP image." }
                                val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                                state.act { addImageAsset(name, "image/webp", bounds.outWidth, bounds.outHeight, encoded) }
                                    ?: error("Could not add WebP image")
                                imageImported++
                            }
                        }
                        name.endsWith(".png", true) || name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) ||
                            name.endsWith(".webp", true) || mime in setOf("image/png", "image/jpeg", "image/webp") -> {
                            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, 32 * 1024 * 1024) } ?: error("no stream") }
                            require(bytes.size <= 32 * 1024 * 1024) { "Image is larger than the 32 MB import limit." }
                            val imageMime = when {
                                name.endsWith(".png", true) || mime == "image/png" -> "image/png"
                                name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) || mime == "image/jpeg" -> "image/jpeg"
                                else -> "image/webp"
                            }
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Invalid or unsupported image." }
                            val encoded = Base64.encodeToString(bytes, Base64.NO_WRAP)
                            state.act { addImageAsset(name, imageMime, bounds.outWidth, bounds.outHeight, encoded) }
                                ?: error("Could not add image layer")
                            imageImported++
                        }
                        name.endsWith(".tgs", true) || name.endsWith(".json", true) || mime.contains("gzip") || mime.contains("json") -> {
                            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { readBoundedBytes(it, 64 * 1024 * 1024) } ?: error("no stream") }
                            val document = TgsCodec.read(bytes)
                            state.act { addTgsComposition(document) } ?: error("Could not add TGS composition")
                            tgsImported++
                        }
                        else -> error("Unsupported media type: " + mime.ifBlank { name.substringAfterLast('.').ifBlank { "unknown" } })
                    }
                }.onFailure { failed++; failureDetails += name + ": " + describeMediaFailure(it) }
            }
            }
            state.updatePanel(PanelTab.LAYERS)
            state.message = if (lang == Lang.FA) {
                "$svgImported SVG، $imageImported تصویر، $sequenceImported توالی متحرک، $videoImported ویدئو، $audioImported صدا و $tgsImported کامپوزیشن وارد شد؛ $failed خطا" + failureDetails.firstOrNull()?.let { "\n" + it }.orEmpty()
            } else {
                "$svgImported SVG, $imageImported image(s), $sequenceImported animated sequence(s), $videoImported video(s), $audioImported audio track(s), and $tgsImported TGS composition(s) imported; $failed failed" + failureDetails.firstOrNull()?.let { "\n" + it }.orEmpty()
            }
            pendingImportParent = null
        }
    }

    // playback
    LaunchedEffect(state.playing) {
        if (!state.playing) return@LaunchedEffect
        var last = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            val now = androidx.compose.runtime.withFrameNanos { it }
            val dt = (now - last) / 1e9; last = now
            var f = state.frame + dt * doc.frameRate
            val last1 = doc.outPoint - 1
            if (f > last1) {
                if (state.loop) f = doc.inPoint + (f - doc.inPoint) % max(1.0, doc.outPoint - doc.inPoint)
                else { state.seek(last1); state.playing = false; return@LaunchedEffect }
            }
            state.seek(f)
        }
    }
    LaunchedEffect(state.message) { if (state.message != null) { delay(3200); state.message = null } }
    LaunchedEffect(state.previewMode) { if (state.previewMode) { state.playing = true; state.loop = true; state.viewFitted = false; state.fit(state.fitSize.x, state.fitSize.y) } }

    BackHandler {
        when {
            state.previewMode -> { state.previewMode = false; state.playing = false }
            state.toolSettingsOpen -> state.cancelToolSettings()
            state.penPath != null -> { state.penPath = null; state.changed() }
            state.panel != null -> state.updatePanel(null)
            state.tool != Tool.SELECT -> { state.tool = Tool.SELECT; state.changed() }
            state.dirty -> showLeave = true
            else -> onExit()
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(StudioColors.Background)) {
        // Alight Motion-inspired workspace: a single preview surface above a continuous timeline dock.
        // The dock gets a stable, larger share of the portrait viewport so layer clips remain usable.
        val workspacePanelHeight = (maxHeight * 0.48f).coerceIn(300.dp, 440.dp)
        val screenHeight = maxHeight
        Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (!state.previewMode) Ltr { TopBar(state, { if (state.toolSettingsOpen) state.cancelToolSettings() else if (state.dirty) showLeave = true else onExit() }, ::save, { state.confirmToolSettings(); showExport = true }, { menu = true }, menu, { menu = false }, { state.confirmToolSettings(); state.previewMode = true }, { showRename = true }, { state.confirmToolSettings(); showCanvasSize = true }, { showFontSettings = true }) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                CanvasArea(state, { pendingImportParent = null; editingTextTarget = null; showText = true }, { showMediaChooser = true })
                Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).width(38.dp).height(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (state.viewportControlMode) StudioColors.Accent else StudioColors.Panel.copy(alpha = 0.94f))
                        .clickable { state.viewportControlMode = !state.viewportControlMode },
                    contentAlignment = Alignment.Center,
                ) { Text("⌕", color = Color.White, fontSize = 24.sp) }

                state.message?.let { m ->
                    Text(m, color = Color.White, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp, start = 12.dp, end = 12.dp).clip(RoundedCornerShape(12.dp)).background(StudioColors.PanelHigh).padding(horizontal = 14.dp, vertical = 8.dp))
                }
                if (state.previewMode) IconBtn(Ic.Close, { state.previewMode = false; state.playing = false }, Modifier.align(Alignment.TopStart).padding(8.dp).background(Color(0x99000000), RoundedCornerShape(12.dp)), tint = Color.White)
            }

            if (!state.previewMode) {
                // One compact transport strip; timeline editing actions are kept in the timeline dock.
                Ltr { PlaybackBar(state) }
                Column(Modifier.fillMaxWidth().height(workspacePanelHeight).background(StudioColors.Panel)) {
                    Box(Modifier.fillMaxWidth().height(1.dp).background(StudioColors.Divider))
                    PanelTabBar(state)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when (state.panel ?: PanelTab.TIMELINE) {
                            PanelTab.TIMELINE -> TimelinePanel(state)
                            PanelTab.EFFECTS -> EffectsPanel(state)
                            PanelTab.TOOLS -> ToolsPanel(state,
                                onText = { pendingImportParent = null; editingTextTarget = null; showText = true },
                                onSvg = { showMediaChooser = true },
                            )
                            PanelTab.PROPERTIES -> Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                if (state.session.selection.isEmpty()) {
                                    Text(tr("Select a layer to edit its properties.", "برای ویرایش ویژگی‌ها یک لایه انتخاب کنید."), color = StudioColors.TextMuted, fontSize = 12.sp)
                                } else {
                                    ContextBars(state, Modifier.fillMaxWidth())
                                    ToolWindowProperties(state)
                                    if (state.toolSettingsOpen) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            SmallButton(tr("Cancel", "انصراف"), { state.cancelToolSettings() }, modifier = Modifier.weight(1f))
                                            SmallButton(tr("Apply changes", "تأیید تغییرات"), { state.confirmToolSettings() }, primary = true, modifier = Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                            PanelTab.LAYERS -> LayersPanel(
                                state,
                                onReplacePathFromSvg = { target ->
                                    svgPathReplaceTarget = target
                                    svgPathReplacePicker.launch(arrayOf("image/svg+xml", "image/svg", "application/xml", "text/xml", "*/*"))
                                },
                                onAddTextToTarget = { target ->
                                    pendingImportParent = target
                                    editingTextTarget = null
                                    showText = true
                                },
                                onEditText = { target ->
                                    pendingImportParent = null
                                    editingTextTarget = target
                                    showText = true
                                },
                                onImportSvgToTarget = { target ->
                                    pendingImportParent = target
                                    mediaPicker.launch(arrayOf("image/svg+xml", "image/svg", "application/xml", "text/xml"))
                                },
                                onEditLiveTextLayer = { target ->
                                    editingLiveTextLayer = target
                                },
                                onConvertLiveTextLayer = { target ->
                                    val scene = SceneBuilder(state.session.doc).build(state.session.frame)
                                    fun findLayer(layers: List<SceneLayer>): SceneLayer? {
                                        layers.forEach { layer ->
                                            if (layer.ref == target.layer) return layer
                                            findLayer(layer.children)?.let { return it }
                                        }
                                        return null
                                    }
                                    val text = findLayer(scene.layers)?.text
                                    if (text == null) {
                                        state.message = noEditableTextMessage
                                    } else {
                                        val width = text.wrapWidth.coerceIn(8.0, 4096.0)
                                        val vector = TextRaster.vectorOutlines(
                                            text = text.text,
                                            sizePx = text.fontSize.toFloat(),
                                            bold = text.fontWeight >= 600,
                                            italic = text.italic,
                                            fontFamily = text.fontFamily,
                                            fontPath = state.fontPath?.takeIf { it.isNotBlank() },
                                            alignment = text.alignment,
                                            tracking = text.tracking.toFloat(),
                                            wrapWidth = width.toInt(),
                                            lineHeightPx = text.lineHeight.toFloat(),
                                            fontWeight = text.fontWeight,
                                        )
                                        val outlines = vector?.contours.orEmpty()
                                        val anchorOffset = when (text.alignment) {
                                            1 -> -width.toDouble()
                                            2 -> -width / 2.0
                                            else -> 0.0
                                        }
                                        val paths = outlines.map { outline ->
                                            val vertices = outline.v.copyOf()
                                            for (i in vertices.indices step 2) {
                                                vertices[i] += anchorOffset - 12.0
                                                vertices[i + 1] -= 12.0
                                            }
                                            Bezier(outline.closed, vertices, outline.inT.copyOf(), outline.outT.copyOf())
                                        }
                                        val converted = paths.isNotEmpty() && state.act {
                                            convertLiveTextLayerToShapes(target.layer, paths, text.color, text.strokeColor, text.strokeWidth)
                                        }
                                        state.message = if (converted) {
                                            conversionSuccessMessage
                                        } else {
                                            conversionFailedMessage
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        if (!state.previewMode && state.panel != PanelTab.PROPERTIES) ToolSettingsWindow(state, screenHeight - workspacePanelHeight, workspacePanelHeight)
        if (!state.previewMode && state.touchpadWindowOpen) PathTouchpadWindow(state, screenHeight - workspacePanelHeight, workspacePanelHeight)
        }
    }

    if (showFontSettings) {
        var familyMenuOpen by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showFontSettings = false },
            containerColor = StudioColors.Panel,
            title = { Text(tr("App font & text size", "فونت و اندازه نوشته‌های برنامه"), color = StudioColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(tr("Text size", "اندازه نوشته") + " · ${(uiFontScale * 100).toInt()}%", color = StudioColors.TextPrimary)
                    Slider(value = uiFontScale, onValueChange = { uiFontScale = it }, valueRange = 0.8f..1.4f)
                    Box {
                        SmallButton(tr("Font: ", "فونت: ") + when (uiFontFamily) {
                            "serif" -> tr("Serif", "سریف")
                            "mono" -> tr("Monospace", "تک‌فاصله")
                            "cursive" -> tr("Cursive", "دست‌نویس")
                            else -> tr("Sans", "ساده")
                        }, { familyMenuOpen = true })
                        DropdownMenu(expanded = familyMenuOpen, onDismissRequest = { familyMenuOpen = false }) {
                            listOf("sans" to tr("Sans", "ساده"), "serif" to tr("Serif", "سریف"), "mono" to tr("Monospace", "تک‌فاصله"), "cursive" to tr("Cursive", "دست‌نویس")).forEach { (key, label) ->
                                DropdownMenuItem(text = { Text(label, color = if (uiFontFamily == key) StudioColors.Accent else StudioColors.TextPrimary) }, onClick = { uiFontFamily = key; familyMenuOpen = false })
                            }
                        }
                    }
                    Text(tr("Applies to the app interface, not text objects in the composition.", "این تنظیم روی رابط برنامه اعمال می‌شود، نه متن‌های داخل پروژه."), color = StudioColors.TextMuted, fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    uiPrefs.uiFontScale = uiFontScale
                    uiPrefs.uiFontFamily = uiFontFamily
                    ir.sina.tgsstudio.ui.StudioTextSettings.configure(uiFontScale, uiFontFamily)
                    showFontSettings = false
                }) { Text(tr("Apply", "اعمال"), color = StudioColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = { uiFontScale = uiPrefs.uiFontScale; uiFontFamily = uiPrefs.uiFontFamily; showFontSettings = false }) {
                    Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted)
                }
            },
        )
    }

    if (svgPathReplaceTarget != null && svgPathReplaceChoices.isNotEmpty()) {
        val target = svgPathReplaceTarget!!
        val selectedCount = svgPathReplaceSelection.size
        AlertDialog(
            onDismissRequest = ::clearSvgPathReplacement,
            containerColor = StudioColors.Panel,
            title = { Text(tr("Choose SVG paths", "انتخاب مسیرهای SVG"), color = StudioColors.TextPrimary) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = selectedCount == svgPathReplaceChoices.size,
                            onCheckedChange = { checked -> svgPathReplaceSelection = if (checked) svgPathReplaceChoices.indices.toSet() else emptySet() },
                        )
                        Text(
                            if (selectedCount == svgPathReplaceChoices.size) tr("Clear selection", "لغو انتخاب همه")
                            else tr("Select all paths", "انتخاب همه مسیرها"),
                            color = StudioColors.Accent,
                        )
                    }
                    Text(
                        tr("$selectedCount of ${svgPathReplaceChoices.size} selected", "$selectedCount از ${svgPathReplaceChoices.size} مسیر انتخاب شده"),
                        color = StudioColors.TextMuted, fontSize = 11.sp,
                    )
                    svgPathReplaceChoices.forEachIndexed { index, choice ->
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = index in svgPathReplaceSelection,
                                onCheckedChange = { checked ->
                                    svgPathReplaceSelection = if (checked) svgPathReplaceSelection + index else svgPathReplaceSelection - index
                                },
                            )
                            Text(choice.label, color = StudioColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.clickable { svgPathReplaceSelection = if (index in svgPathReplaceSelection) svgPathReplaceSelection - index else svgPathReplaceSelection + index })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { applySvgPathReplacement(target, svgPathReplaceChoices) },
                    enabled = selectedCount > 0,
                ) { Text(tr("Replace with selected", "جایگزینی با مسیرهای انتخاب‌شده"), color = StudioColors.Accent) }
            },
            dismissButton = {
                TextButton(onClick = ::clearSvgPathReplacement) {
                    Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted)
                }
            },
        )
    }

    if (showMediaChooser) {
        AlertDialog(
            onDismissRequest = { showMediaChooser = false },
            containerColor = StudioColors.Panel,
            title = { Text(tr("Import media", "وارد کردن رسانه"), color = StudioColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(tr("Choose what you want to import. The file browser will then show matching files.", "نوع فایل موردنظر را انتخاب کنید؛ سپس فایل‌گزین گوشی فایل‌های مرتبط را نشان می‌دهد."), color = StudioColors.TextMuted, fontSize = 12.sp)
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }) { Text(tr("Still images · PNG / JPG / WebP", "تصویر ثابت · PNG / JPG / WebP"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("image/svg+xml", "image/svg", "application/xml", "text/xml")) }) { Text(tr("Vector · SVG", "وکتور · SVG"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("video/mp4", "video/webm")) }) { Text(tr("Video · MP4 / WebM", "ویدئو · MP4 / WebM"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("audio/mpeg")) }) { Text(tr("Audio · MP3", "صدا · MP3"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("image/gif", "image/webp")) }) { Text(tr("Animated image · GIF / WebP", "تصویر متحرک · GIF / WebP"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("application/gzip", "application/json", "application/octet-stream", "*/*")) }) { Text(tr("Animation · TGS / Lottie JSON", "انیمیشن · TGS / Lottie JSON"), color = StudioColors.TextPrimary) }
                    TextButton(onClick = { showMediaChooser = false; mediaPicker.launch(arrayOf("image/svg+xml", "image/png", "image/jpeg", "image/webp", "image/gif", "video/mp4", "video/webm", "audio/mpeg", "application/gzip", "application/json", "*/*")) }) { Text(tr("All supported media", "همه رسانه‌های پشتیبانی‌شده"), color = StudioColors.Accent) }
                }
            },
            confirmButton = { TextButton(onClick = { showMediaChooser = false }) { Text(tr("Close", "بستن"), color = StudioColors.TextMuted) } },
        )
    }

    exportError?.let { details ->
        AlertDialog(
            onDismissRequest = { exportError = null },
            containerColor = StudioColors.Panel,
            title = { Text(tr("Export failed · full details", "خروجی ناموفق بود · جزئیات کامل"), color = StudioColors.TextPrimary) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())
                ) {
                    Text(details, color = StudioColors.TextMuted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { clipboardManager.setText(AnnotatedString(details)) }) {
                        Text(tr("Copy details", "کپی خطا"), color = StudioColors.Accent)
                    }
                    TextButton(onClick = { exportError = null }) {
                        Text(tr("Close", "بستن"), color = StudioColors.TextPrimary)
                    }
                }
            },
        )
    }

    exportProgress?.let { progress ->
        val timeLabel = progress.remainingMs?.let {
            val seconds = (it / 1000L).coerceAtLeast(0L)
            "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
        } ?: if (lang == Lang.FA) "در حال محاسبه…" else "Calculating…"
        val stageLabel = when (progress.stage) {
            AnimationExportStage.RENDERING -> tr("Rendering frames", "رندر فریم‌ها")
            AnimationExportStage.ENCODING -> tr("Encoding media", "کدگذاری رسانه")
            AnimationExportStage.VERIFYING -> tr("Verifying output", "بررسی فایل خروجی")
            AnimationExportStage.SAVING -> tr("Saving file", "ذخیره فایل")
            AnimationExportStage.COMPLETE -> tr("Completed", "تکمیل شد")
        }
        AlertDialog(
            onDismissRequest = {},
            containerColor = StudioColors.Panel,
            title = { Text(tr("Export in progress", "در حال خروجی گرفتن"), color = StudioColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stageLabel, color = StudioColors.TextPrimary, modifier = Modifier.weight(1f))
                        Text("${progress.percent}%", color = StudioColors.Accent, fontSize = 17.sp)
                    }
                    LinearProgressIndicator(progress = progress.percent / 100f, modifier = Modifier.fillMaxWidth())
                    Text(tr("File: ${exportFileName.ifBlank { state.projectName + "." + progress.format.name.lowercase() }}", "فایل: ${exportFileName.ifBlank { state.projectName + "." + progress.format.name.lowercase() }}"), color = StudioColors.TextMuted, fontSize = 12.sp)
                    Text(tr("Format: ${progress.format.name} · ${progress.width} × ${progress.height} px · ${progress.fps} fps", "فرمت: ${progress.format.name} · ${progress.width} × ${progress.height} پیکسل · ${progress.fps} فریم"), color = StudioColors.TextMuted, fontSize = 12.sp)
                    Text(tr("Frames: ${progress.completedFrames} / ${progress.totalFrames} · Duration: ${"%.2f".format(progress.totalFrames.toDouble() / progress.fps.coerceAtLeast(1))} s", "فریم‌ها: ${progress.completedFrames} / ${progress.totalFrames} · مدت: ${"%.2f".format(progress.totalFrames.toDouble() / progress.fps.coerceAtLeast(1))} ثانیه"), color = StudioColors.TextMuted, fontSize = 12.sp)
                    Text(
                        if (progress.format == AnimationOutput.MP4) tr("Transparency: Off (MP4)", "شفافیت: ندارد (MP4)") else tr("Transparency: Alpha-capable output", "شفافیت: خروجی دارای کانال آلفا"),
                        color = StudioColors.TextMuted, fontSize = 12.sp,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Estimated time left", "زمان باقی‌مانده"), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(timeLabel, color = StudioColors.TextPrimary, fontSize = 13.sp)
                    }
                    if (progress.outputBytes > 0L) Text(tr("Current file size: ${"%.2f".format(progress.outputBytes / 1048576.0)} MB", "حجم فعلی فایل: ${"%.2f".format(progress.outputBytes / 1048576.0)} مگابایت"), color = StudioColors.TextMuted, fontSize = 11.sp)
                }
            },
            confirmButton = {},
        )
    }

    if (showExport) {
        val selectedLayer = state.session.selection.firstOrNull()?.layer
        val selectedLayerName = selectedLayer?.let { state.session.index.layerRaw(it)?.string("nm") ?: ("Layer " + (it.index + 1)) }
        ExportDialog(
            doc = doc,
            onExport = { kind -> showExport = false; launchExport(kind) },
            onExportAnimation = { kind, settings -> showExport = false; launchExport(kind, settings = settings) },
            hasSelectedLayer = selectedLayer != null,
            selectedLayerName = selectedLayerName,
            onExportSelected = { kind -> showExport = false; launchExport(kind, selectedLayer) },
            onDismiss = { showExport = false },
        )
    }
    if (showCanvasSize) CanvasWorkspaceDialog(
        state = state,
        onApplySize = { width, height ->
            state.act { setCanvasSize(width, height) }
            state.viewFitted = false
            state.fit(state.fitSize.x, state.fitSize.y)
            showCanvasSize = false
        },
        onDismiss = { showCanvasSize = false },
    )
    editingLiveTextLayer?.let { target ->
        LiveTextDialog(state, target) { editingLiveTextLayer = null }
    }
    if (showText) TextDialog(
        state = state,
        onImportFont = { fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/octet-stream")) },
        onDismiss = { showText = false; pendingImportParent = null; editingTextTarget = null },
        parent = pendingImportParent,
        editingTarget = editingTextTarget,
    )
    if (showRename) NameDialog(tr("Project name", "نام پروژه"), state.projectName, { n -> state.projectName = n; store.rename(state.projectId, n); doc.name = n; showRename = false; state.changed() }, { showRename = false })
    if (showLeave) ConfirmDialog(
        tr("Unsaved changes", "تغییرات ذخیره‌نشده"), tr("Save your changes before leaving?", "قبل از خروج تغییرات ذخیره شود؟"), tr("Save", "ذخیره"),
        { save(); showLeave = false; onExit() }, { showLeave = false }, extra = tr("Discard", "دور انداختن") to { showLeave = false; onExit() },
    )
}

@Composable
private fun CanvasArea(state: EditorState, onText: () -> Unit, onSvg: () -> Unit) {
    EditorCanvas(state)
}

@Composable
private fun ToolsPanel(state: EditorState, onText: () -> Unit, onSvg: () -> Unit) {
    val toolsOpen = true
    var expandedToolGroups by remember { mutableStateOf(setOf("selection", "paths", "shapes", "drawing")) }
    fun toggleToolGroup(key: String) { expandedToolGroups = if (key in expandedToolGroups) expandedToolGroups - key else expandedToolGroups + key }
    val doc = state.session.doc
    val centerX = doc.width / 2.0
    val centerY = doc.height / 2.0
    fun finishAdd() {
        state.tool = Tool.SELECT
    }
    fun addObject(block: ir.sina.tgsstudio.editor.EditorSession.() -> Unit) {
        state.act(block)
        finishAdd()
    }
    fun addNull() {
        state.act {
            edit("Add null") {
                val layer = Creator.nullLayer(doc, doc.root.arr("layers"), "Null")
                Creator.insertLayer(doc, null, layer)
            }
        }
        finishAdd()
    }
    fun addLinkedNull() {
        val children = state.session.selection.map { it.layer }.distinct()
        if (children.isEmpty()) {
            state.message = if (state.isFa) "ابتدا یک یا چند لایه را انتخاب کنید." else "Select one or more layers first."
        } else {
            state.act { createNullParent(children) }
            finishAdd()
        }
    }
    Column(Modifier.fillMaxSize().background(StudioColors.Panel).padding(5.dp)) {
        Column(Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (toolsOpen) {
                Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ic.Tools, StudioColors.Accent, 21.dp)
                    Text(tr("Tools", "ابزارها"), color = StudioColors.TextPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f).padding(start = 8.dp))
                    IconBtn(Ic.Chevron, { state.updatePanel(PanelTab.LAYERS) }, size = 36.dp, iconSize = 18.dp)
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(StudioColors.Divider))
                Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState())) {
                    ToolGroupLabel(tr("Create & import", "افزودن و ورود"))
                    ToolDrawerAction(Ic.Text, tr("Add text", "افزودن متن"), onText)
                    ToolDrawerAction(Ic.Svg, tr("Import media", "افزودن رسانه"), onSvg)
                    Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(StudioColors.Divider))
                    ToolGroupHeader(tr("Selection & navigation", "انتخاب و جابه‌جایی"), "selection" in expandedToolGroups) { toggleToolGroup("selection") }
                    if ("selection" in expandedToolGroups) {
                        ToolDrawerItem(state, Tool.SELECT, Ic.Select, tr("Select", "انتخاب"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.HAND, Ic.Hand, tr("Pan / Hand", "جابجایی بوم"), { state.toolsDrawerOpen = false })
                    }
                    ToolGroupHeader(tr("Path & node editing", "مسیر و ویرایش گره"), "paths" in expandedToolGroups) { toggleToolGroup("paths") }
                    if ("paths" in expandedToolGroups) {
                        ToolDrawerItem(state, Tool.PEN, Ic.Pen, tr("Bezier Pen", "قلم بزیه"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.NODE, Ic.Node, tr("Node Editor", "ویرایش گره‌ها"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.ADD_NODE, Ic.AddNode, tr("Add Anchor Point", "افزودن نقطه اتصال"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.DELETE_NODE, Ic.DeleteNode, tr("Delete Anchor Point", "حذف نقطه اتصال"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.SMOOTH_NODE, Ic.SmoothNode, tr("Smooth Point", "نقطه منحنی"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.CORNER_NODE, Ic.CornerNode, tr("Corner Point", "نقطه گوشه"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.LINE, Ic.Line, tr("Line", "خط"), { state.toolsDrawerOpen = false })
                    }
                    ToolGroupHeader(tr("Geometric shapes", "اشکال هندسی"), "shapes" in expandedToolGroups) { toggleToolGroup("shapes") }
                    if ("shapes" in expandedToolGroups) {
                        ToolDrawerItem(state, Tool.RECT, Ic.Rect, tr("Rectangle", "مستطیل"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.ELLIPSE, Ic.Ellipse, tr("Ellipse", "بیضی"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.STAR, Ic.Star, tr("Star", "ستاره"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.POLYGON, Ic.Polygon, tr("Polygon", "چندضلعی"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.ARC, Ic.Arc, tr("Arc", "کمان"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.SPIRAL, Ic.Spiral, tr("Spiral", "مارپیچ"), { state.toolsDrawerOpen = false })
                    }
                    ToolGroupHeader(tr("Freehand drawing", "طراحی آزاد"), "drawing" in expandedToolGroups) { toggleToolGroup("drawing") }
                    if ("drawing" in expandedToolGroups) {
                        ToolDrawerItem(state, Tool.DRAW, Ic.Draw, tr("Freehand", "طراحی آزاد"), { state.toolsDrawerOpen = false })
                        ToolDrawerItem(state, Tool.ERASE, Ic.Eraser, tr("Stroke Eraser", "پاک‌کن خطوط"), { state.toolsDrawerOpen = false })
                    }
                    ToolDrawerAction(Ic.Fit, tr("Fit canvas", "برازش بوم")) { state.fit(state.fitSize.x, state.fitSize.y) }
                    Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(1.dp).background(StudioColors.Divider))
                }
            }
        }
    }
}

@Composable
private fun ToolSettingsWindow(state: EditorState, dockTop: androidx.compose.ui.unit.Dp, dockHeight: androidx.compose.ui.unit.Dp) {
    if (!state.toolSettingsOpen) return
    val toolName = when (state.tool) {
        Tool.SELECT -> tr("Selection", "انتخاب")
        Tool.HAND -> tr("Hand / Navigation", "دست / ناوبری")
        Tool.PEN -> tr("Bezier Pen", "قلم بزیه")
        Tool.NODE -> tr("Node Editor", "ویرایش گره")
        Tool.ADD_NODE -> tr("Add Anchor Point", "افزودن گره")
        Tool.DELETE_NODE -> tr("Delete Anchor Point", "حذف گره")
        Tool.SMOOTH_NODE -> tr("Smooth Point", "نقطه نرم")
        Tool.CORNER_NODE -> tr("Corner Point", "نقطه گوشه")
        Tool.LINE -> tr("Line", "خط")
        Tool.RECT -> tr("Rectangle", "مستطیل")
        Tool.ELLIPSE -> tr("Ellipse", "بیضی")
        Tool.STAR -> tr("Star", "ستاره")
        Tool.POLYGON -> tr("Polygon", "چندضلعی")
        Tool.ARC -> tr("Arc", "کمان")
        Tool.SPIRAL -> tr("Spiral", "مارپیچ")
        Tool.DRAW -> tr("Freehand Drawing", "طراحی آزاد")
        Tool.ERASE -> tr("Stroke Eraser", "پاک‌کن خطوط")
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        var measuredWindow by remember { mutableStateOf(IntSize.Zero) }
        val availableWidth = (maxWidth - 16.dp).coerceAtLeast(1.dp)
        val availableHeight = (maxHeight - 16.dp).coerceAtLeast(120.dp)
        val windowWidth = availableWidth
        val windowHeight = minOf((dockHeight - 16.dp).coerceAtLeast(120.dp), availableHeight)
        val maxLeft = (constraints.maxWidth - measuredWindow.width).coerceAtLeast(0)
        val maxTop = (constraints.maxHeight - measuredWindow.height).coerceAtLeast(0)
        val baseLeft = ((constraints.maxWidth - measuredWindow.width) / 2).coerceAtLeast(0)
        val dockTopPx = with(LocalDensity.current) { dockTop.roundToPx() }
        val dockHeightPx = with(LocalDensity.current) { dockHeight.roundToPx() }
        val baseTop = (dockTopPx + (dockHeightPx - measuredWindow.height) / 2).coerceIn(0, maxTop)
        val left = (baseLeft + state.toolSettingsOffset.x.roundToInt()).coerceIn(0, maxLeft)
        val top = (baseTop + state.toolSettingsOffset.y.roundToInt()).coerceIn(0, maxTop)
        val compactMaxHeight = windowHeight
        val toolIcon = when (state.tool) {
            Tool.SELECT -> Ic.Select
            Tool.HAND -> Ic.Hand
            Tool.PEN -> Ic.Pen
            Tool.NODE, Tool.ADD_NODE, Tool.DELETE_NODE, Tool.SMOOTH_NODE, Tool.CORNER_NODE -> Ic.Node
            Tool.LINE -> Ic.Line
            Tool.RECT -> Ic.Rect
            Tool.ELLIPSE -> Ic.Ellipse
            Tool.STAR -> Ic.Star
            Tool.POLYGON -> Ic.Polygon
            Tool.ARC -> Ic.Arc
            Tool.SPIRAL -> Ic.Spiral
            Tool.DRAW -> Ic.Draw
            Tool.ERASE -> Ic.Eraser
        }
        CompositionLocalProvider(LocalLayoutDirection provides if (state.isFa) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(
            Modifier.align(Alignment.TopStart)
                .absoluteOffset { IntOffset(left, top) }
                .onSizeChanged { measuredWindow = it }
                .width(windowWidth)
                .height(compactMaxHeight)
                .zIndex(1000f)
                .clip(RoundedCornerShape(18.dp))
                .background(StudioColors.Panel.copy(alpha = 0.99f))
                .border(1.dp, StudioColors.Accent.copy(alpha = 0.42f), RoundedCornerShape(18.dp)),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .pointerInput(maxLeft, maxTop) {
                        detectDragGestures { change, dragAmount ->
                            change.consume()
                            state.toolSettingsOffset = state.toolSettingsOffset.copy(
                                x = (state.toolSettingsOffset.x + dragAmount.x).coerceIn(-baseLeft.toFloat(), (maxLeft - baseLeft).toFloat()),
                                y = (state.toolSettingsOffset.y + dragAmount.y).coerceIn(-baseTop.toFloat(), (maxTop - baseTop).toFloat()),
                            )
                        }
                    }
                    .background(StudioColors.PanelRaised)
                    .padding(start = 9.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.width(28.dp).height(28.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(StudioColors.AccentSoft),
                    contentAlignment = Alignment.Center,
                ) { Icon(toolIcon, StudioColors.Accent, 21.dp) }
                Column(
                    Modifier.weight(1f).padding(start = 7.dp),
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        toolName,
                        color = StudioColors.TextPrimary,
                        fontSize = 12.sp,
                        maxLines = 1,
                    )
                    Text(
                        tr("DRAG TO MOVE", "برای جابه‌جایی بکشید"),
                        color = StudioColors.TextMuted,
                        fontSize = 8.sp,
                        maxLines = 1,
                    )
                }
                SmallButton(tr("Touchpad", "تاچ‌پد"), { state.touchpadWindowOpen = !state.touchpadWindowOpen })
                IconBtn(Ic.Close, { state.cancelToolSettings() }, size = 30.dp, iconSize = 16.dp)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(StudioColors.Divider))
            Column(
                Modifier.fillMaxWidth().weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ContextBars(state, Modifier.fillMaxWidth())
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(StudioColors.Divider))
            Row(
                Modifier.fillMaxWidth()
                    .background(StudioColors.PanelRaised)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SmallButton(
                    tr("Cancel", "انصراف"),
                    { state.cancelToolSettings() },
                    modifier = Modifier.weight(1f),
                )
                SmallButton(
                    tr("Apply changes", "تأیید تغییرات"),
                    { state.confirmToolSettings() },
                    primary = true,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        }
    }
    }
}
@Composable
private fun ToolGroupHeader(label: String, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
            .padding(start = 8.dp, end = 5.dp, top = 9.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = StudioColors.TextMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
        Icon(if (expanded) Ic.ChevronDown else Ic.Chevron, StudioColors.TextMuted, 14.dp)
    }
}

@Composable
private fun ToolGroupLabel(label: String) {
    Text(label, color = StudioColors.TextMuted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(start = 9.dp, top = 10.dp, bottom = 3.dp))
}

@Composable
private fun ToolDrawerItem(state: EditorState, tool: Tool, icon: Ic, label: String, close: () -> Unit) {
    val active = state.tool == tool
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(9.dp))
            .background(if (active) StudioColors.AccentSoft else Color.Transparent)
            .clickable {
                state.tool = tool
                if (tool != Tool.PEN) state.penPath = null
                state.changed()
                // Close the drawer after every tool selection; the selected tool remains active.
                close()
            }.padding(horizontal = 7.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, if (active) StudioColors.Accent else StudioColors.TextPrimary, 21.dp)
        Text(label, color = if (active) StudioColors.Accent else StudioColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.padding(start = 9.dp))
        if (active) {
            androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            Icon(Ic.Check, StudioColors.Accent, 15.dp)
        }
    }
}

@Composable
private fun ToolDrawerAction(icon: Ic, label: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(9.dp))
            .clickable(onClick = onClick).padding(horizontal = 7.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, StudioColors.TextPrimary, 19.dp)
        Text(label, color = StudioColors.TextPrimary, fontSize = 12.sp, modifier = Modifier.padding(start = 9.dp))
    }
}

@Composable
private fun TopBar(state: EditorState, onBack: () -> Unit, onSave: () -> Unit, onExport: () -> Unit, onMore: () -> Unit, menuOpen: Boolean, onMenuClose: () -> Unit, onPreview: () -> Unit, onRename: () -> Unit, onCanvasSize: () -> Unit, onFontSettings: () -> Unit) {
    val tick = state.tick
    Row(
        Modifier.fillMaxWidth().height(48.dp).background(StudioColors.Panel).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBtn(Ic.Back, onBack, size = 42.dp, iconSize = 22.dp)
        Column(
            Modifier.weight(1f).clickable(onClick = onRename).padding(start = 7.dp, end = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(state.projectName, color = StudioColors.TextPrimary, fontSize = 14.sp, maxLines = 1)
                if (state.dirty) Dot(StudioColors.Warning, 7.dp)
            }
            Text(
                "${state.session.doc.width} × ${state.session.doc.height}  ·  ${fmt(state.session.doc.frameRate, 0)} FPS",
                color = StudioColors.TextMuted, fontSize = 10.sp, maxLines = 1,
            )
        }
        Box(Modifier.width(1.dp).height(28.dp).background(StudioColors.Divider))
        IconBtn(Ic.Undo, { state.confirmToolSettings(); state.act { undo() } }, enabled = state.session.history.canUndo && tick >= 0, size = 40.dp, iconSize = 21.dp)
        IconBtn(Ic.Redo, { state.confirmToolSettings(); state.act { redo() } }, enabled = state.session.history.canRedo && tick >= 0, size = 40.dp, iconSize = 21.dp)
        IconBtn(Ic.Save, onSave, enabled = state.dirty, size = 40.dp, iconSize = 21.dp)
        IconBtn(Ic.Export, onExport, size = 40.dp, iconSize = 21.dp, tint = StudioColors.Accent)
        Box {
            IconBtn(Ic.More, onMore, size = 38.dp)
            DropdownMenu(menuOpen, onMenuClose, containerColor = StudioColors.PanelRaised) {
                DropdownMenuItem(text = { Text(tr("Preview", "پیش‌نمایش"), color = StudioColors.TextPrimary) }, onClick = { onMenuClose(); onPreview() })
                DropdownMenuItem(text = { Text(tr("Rename project", "تغییر نام پروژه"), color = StudioColors.TextPrimary) }, onClick = { onMenuClose(); onRename() })
                DropdownMenuItem(text = { Text(tr("Fit to screen", "جای‌دهی در صفحه"), color = StudioColors.TextPrimary) }, onClick = { onMenuClose(); state.fit(state.fitSize.x, state.fitSize.y) })
                DropdownMenuItem(text = { Text(tr("Canvas & workspace…", "تنظیمات بوم و محیط…"), color = StudioColors.TextPrimary) }, onClick = { state.confirmToolSettings(); state.toolSettingsOpen = false; onMenuClose(); onCanvasSize() })
                DropdownMenuItem(text = { Text(tr("App font & text size…", "فونت و اندازه نوشته‌های برنامه…"), color = StudioColors.TextPrimary) }, onClick = { onMenuClose(); onFontSettings() })
            }
        }
    }
}

@Composable
private fun ToolBar(state: EditorState, onText: () -> Unit, onSvg: () -> Unit) {
    val tools = listOf(
        Triple(Tool.SELECT, Ic.Select, tr("Select", "انتخاب")),
        Triple(Tool.HAND, Ic.Hand, tr("Pan", "جابجایی")),
        Triple(Tool.PEN, Ic.Pen, tr("Pen", "قلم")),
        Triple(Tool.NODE, Ic.Node, tr("Node", "گره")),
        Triple(Tool.ADD_NODE, Ic.AddNode, tr("Add node", "افزودن گره")),
        Triple(Tool.DELETE_NODE, Ic.DeleteNode, tr("Delete node", "حذف گره")),
        Triple(Tool.SMOOTH_NODE, Ic.SmoothNode, tr("Smooth", "نرم")),
        Triple(Tool.CORNER_NODE, Ic.CornerNode, tr("Corner", "گوشه")),
        Triple(Tool.LINE, Ic.Line, tr("Line", "خط")),
        Triple(Tool.RECT, Ic.Rect, tr("Rectangle", "مستطیل")),
        Triple(Tool.ELLIPSE, Ic.Ellipse, tr("Ellipse", "بیضی")),
        Triple(Tool.STAR, Ic.Star, tr("Star", "ستاره")),
        Triple(Tool.POLYGON, Ic.Polygon, tr("Polygon", "چندضلعی")),
        Triple(Tool.ARC, Ic.Arc, tr("Arc", "کمان")),
        Triple(Tool.SPIRAL, Ic.Spiral, tr("Spiral", "مارپیچ")),
        Triple(Tool.DRAW, Ic.Draw, tr("Draw", "نقاشی")),
        Triple(Tool.ERASE, Ic.Eraser, tr("Eraser", "پاک‌کن")),
    )
    Row(
        Modifier.fillMaxWidth().height(66.dp).background(StudioColors.Background).horizontalScroll(rememberScrollState())
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.Panel).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tools.forEach { (t, ic, label) ->
                Column(
                    Modifier.width(48.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (state.tool == t) StudioColors.AccentSoft else Color.Transparent)
                        .clickable { state.tool = t; if (t != Tool.PEN) state.penPath = null; state.changed() }
                        .padding(vertical = 3.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(ic, if (state.tool == t) StudioColors.Accent else StudioColors.TextPrimary, 20.dp)
                    Text(label, color = if (state.tool == t) StudioColors.Accent else StudioColors.TextMuted, fontSize = 8.sp, maxLines = 1)
                }
            }
        }
        Row(
            Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.Panel).padding(horizontal = 3.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconBtn(Ic.Text, onText, size = 40.dp, iconSize = 20.dp)
            IconBtn(Ic.Svg, onSvg, size = 40.dp, iconSize = 20.dp)
            IconBtn(Ic.Fit, { state.fit(state.fitSize.x, state.fitSize.y) }, size = 40.dp, iconSize = 20.dp)
        }
        Text(
            "${(state.viewScale / (minOf(state.fitSize.x / state.session.doc.width, state.fitSize.y / state.session.doc.height).coerceAtLeast(0.0001f) * 0.92f) * 100).toInt()}%",
            color = StudioColors.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 2.dp),
        )
        Box(Modifier.width(1.dp).height(28.dp).background(StudioColors.Divider))
    }
}

@Composable
private fun ContextBars(state: EditorState, modifier: Modifier) {
    val tick = state.tick
    val sel = state.session.selection
    Column(modifier.padding(bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val pen = state.penPath
        fun updateSelectedRegularShape(points: Int, star: Boolean) {
            val target = state.session.selection.singleOrNull() ?: return
            if (state.session.setRegularShapePoints(target, points, star)) state.changed()
        }
        if (state.tool == Tool.SELECT && sel.isEmpty()) {
            Text(tr("Select an object to access its editing actions.", "برای دسترسی به فرمان‌های ویرایش، یک شیء را انتخاب کنید."), color = StudioColors.TextMuted, fontSize = 12.sp)
        }
        if (state.tool == Tool.HAND) {
            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Canvas navigation", "ناوبری بوم"), color = StudioColors.TextMuted, fontSize = 11.sp)
                SmallButton(tr("Fit canvas", "برازش بوم"), { state.fit(state.fitSize.x, state.fitSize.y) }, ic = Ic.Fit)
            }
        }
        if (state.tool in setOf(Tool.LINE, Tool.RECT, Tool.ELLIPSE, Tool.STAR, Tool.POLYGON, Tool.ARC, Tool.SPIRAL)) {
            when (state.tool) {
                Tool.STAR -> Column(Modifier.clip(RoundedCornerShape(12.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(tr("Star points: ${state.starPoints}", "تعداد پره‌ها: ${state.starPoints}"), color = StudioColors.TextMuted, fontSize = 11.sp)
                    GestureSlider(state.starPoints.toFloat(), 3f..20f, { state.session.beginGesture("Adjust star points") }, { value ->
                        state.starPoints = value.toInt().coerceIn(3, 20)
                        updateSelectedRegularShape(state.starPoints, star = true)
                    }, { state.session.endGesture() })
                }
                Tool.POLYGON -> Column(Modifier.clip(RoundedCornerShape(12.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(tr("Sides: ${state.polygonSides}", "تعداد اضلاع: ${state.polygonSides}"), color = StudioColors.TextMuted, fontSize = 11.sp)
                    GestureSlider(state.polygonSides.toFloat(), 3f..20f, { state.session.beginGesture("Adjust polygon sides") }, { value ->
                        state.polygonSides = value.toInt().coerceIn(3, 20)
                        updateSelectedRegularShape(state.polygonSides, star = false)
                    }, { state.session.endGesture() })
                }
                Tool.ARC -> Column(Modifier.clip(RoundedCornerShape(12.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(tr("Arc angle: ${state.arcDegrees}°", "زاویه کمان: ${state.arcDegrees}°"), color = StudioColors.TextMuted, fontSize = 11.sp)
                    GestureSlider(state.arcDegrees.toFloat(), 30f..360f, { state.session.beginGesture("Adjust arc angle") }, { value ->
                        state.arcDegrees = value.toInt().coerceIn(30, 360)
                        state.updateParametricToolPath(Tool.ARC)
                    }, { state.session.endGesture() })
                }
                Tool.SPIRAL -> Column(Modifier.clip(RoundedCornerShape(12.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(tr("Turns: ${state.spiralTurns}", "تعداد دور: ${state.spiralTurns}"), color = StudioColors.TextMuted, fontSize = 11.sp)
                    GestureSlider(state.spiralTurns.toFloat(), 1f..6f, { state.session.beginGesture("Adjust spiral turns") }, { value ->
                        state.spiralTurns = value.toInt().coerceIn(1, 6)
                        state.updateParametricToolPath(Tool.SPIRAL)
                    }, { state.session.endGesture() })
                }
                else -> Unit
            }
        }
        if (state.tool in setOf(Tool.ADD_NODE, Tool.DELETE_NODE, Tool.SMOOTH_NODE, Tool.CORNER_NODE)) {
            val instruction = when (state.tool) {
                Tool.ADD_NODE -> tr("Tap a path segment to insert an anchor.", "برای افزودن نقطه روی قطعه مسیر بزنید.")
                Tool.DELETE_NODE -> tr("Tap an anchor to remove it.", "برای حذف، روی نقطه اتصال بزنید.")
                Tool.SMOOTH_NODE -> tr("Tap an anchor to create smooth handles.", "برای ساخت دسته منحنی روی نقطه بزنید.")
                else -> tr("Tap an anchor to make it a sharp corner.", "برای تبدیل به گوشه تیز روی نقطه بزنید.")
            }
            Text(instruction, color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 8.dp))
        }
        if (state.tool == Tool.DRAW) PenSettingsBar(state)
        if (state.tool == Tool.ERASE) {
            Text(tr("Drag over pen strokes to erase them. Shapes are never erased.", "روی خط‌های قلم بکشید تا پاک شوند. شکل‌ها پاک نمی‌شوند."), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(horizontal = 12.dp, vertical = 8.dp))
        }
        if (state.tool == Tool.PEN) {
            Ltr {
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (pen == null) tr("Tap to place points; drag to curve. Tap the first point to close.", "برای گذاشتن نقطه بزنید؛ برای منحنی بکشید. برای بستن، نقطهٔ اول را بزنید.") else tr("${pen.count} points", "${pen.count} نقطه"), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp).align(Alignment.CenterVertically))
                    if (pen != null) {
                        SmallButton(tr("Done", "پایان"), { state.act { addFreeform(pen, filled = false) }; state.penPath = null; state.tool = Tool.SELECT; state.changed() }, primary = true, enabled = pen.count >= 2)
                        SmallButton(tr(if (state.penFill) "Fill on close ✓" else "Fill on close", if (state.penFill) "پرکردن هنگام بستن ✓" else "پرکردن هنگام بستن"), { state.penFill = !state.penFill }, primary = state.penFill, enabled = pen.count >= 3)
                        SmallButton(tr("Close", "بستن"), { state.act { addFreeform(PathOps.setClosed(pen, true), filled = state.penFill) }; state.penPath = null; state.tool = Tool.SELECT; state.changed() }, enabled = pen.count >= 3)
                        SmallButton(tr("Cancel", "انصراف"), { state.penPath = null; state.changed() })
                    }
                }
            }
        }
        if (state.tool == Tool.NODE && tick >= 0 && state.session.pathShape() == null) {
            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (state.session.convertibleShape() != null) tr("Convert this shape to a path to edit its points.", "برای ویرایش نقاط، شکل را به مسیر تبدیل کنید.") else tr("Select a path to edit its points.", "برای ویرایش نقاط یک مسیر را انتخاب کنید."), color = StudioColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp))
                if (state.session.convertibleShape() != null) SmallButton(tr("Convert", "تبدیل"), { state.act { convertToPath() } }, primary = true)
            }
        }
        if (state.tool == Tool.NODE && tick >= 0) state.session.pathShape()?.let { ref ->
            val b = state.session.pathBezier(ref)
            val n = state.nodeIndex
            if (b != null && n in 0 until b.count) Ltr {
                Row(Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallButton(tr("Smooth", "نرم"), { state.act { edit("Smooth node") { writePath(ref, PathOps.toSmooth(b, n)) } } })
                    SmallButton(tr("Corner", "گوشه"), { state.act { edit("Corner node") { writePath(ref, PathOps.toCorner(b, n)) } } })
                    SmallButton(tr("Delete", "حذف"), { if (state.act { structuralPathEdit(ref, "Delete node") { PathOps.delete(it, n) } }) state.nodeIndex = -1 else state.message = if (state.isFa) "مسیر حداقل دو نقطه لازم دارد." else "A path needs at least two points." })
                }
            }
        }
        if (state.tool == Tool.SELECT && sel.isNotEmpty() && tick >= 0) Ltr {
            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                IconBtn(Ic.Copy, { state.act { duplicateSelection() } }, size = 40.dp, iconSize = 20.dp)
                IconBtn(Ic.Up, { sel.singleOrNull()?.let { t -> state.act { move(t, -1) } } }, enabled = sel.size == 1, size = 40.dp, iconSize = 20.dp)
                IconBtn(Ic.Down, { sel.singleOrNull()?.let { t -> state.act { move(t, 1) } } }, enabled = sel.size == 1, size = 40.dp, iconSize = 20.dp)
                IconBtn(Ic.Trash, { state.act { deleteSelection() }; state.message = if (state.isFa) "حذف شد — با Undo برمی‌گردد" else "Deleted — Undo brings it back" }, size = 40.dp, iconSize = 20.dp, tint = StudioColors.Danger)
            }
        }
    }
}

@Composable
private fun QuickActionBar(state: EditorState, onText: () -> Unit, onMedia: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(58.dp).background(StudioColors.Background)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        QuickAction(Ic.Tools, tr("Add", "افزودن"), state.toolsDrawerOpen, Modifier.weight(1f)) {
            state.toolsDrawerOpen = !state.toolsDrawerOpen
        }
        QuickAction(Ic.Text, tr("Text", "متن"), false, Modifier.weight(1f), onText)
        QuickAction(Ic.Rect, tr("Shape", "شکل"), state.tool in setOf(Tool.RECT, Tool.ELLIPSE, Tool.STAR, Tool.POLYGON), Modifier.weight(1f)) {
            state.tool = Tool.RECT
            state.toolsDrawerOpen = false
            
            state.changed()
        }
        QuickAction(Ic.Effects, tr("Effects", "افکت"), state.panel == PanelTab.EFFECTS, Modifier.weight(1f)) {
            state.confirmToolSettings()
            state.updatePanel(PanelTab.EFFECTS)
        }
        QuickAction(Ic.Svg, tr("Media", "رسانه"), false, Modifier.weight(1f), onMedia)
    }
}

@Composable
private fun QuickAction(
    icon: Ic,
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .background(if (selected) StudioColors.AccentSoft else StudioColors.Panel)
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, if (selected) StudioColors.Accent else StudioColors.TextPrimary, 19.dp)
        Text(
            label,
            color = if (selected) StudioColors.Accent else StudioColors.TextMuted,
            fontSize = 9.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun PlaybackBar(state: EditorState) {
    val doc = state.session.doc
    val lo = doc.inPoint.toFloat()
    val hi = max(lo + 1f, (doc.outPoint - 1).toFloat())
    var frameInput by remember { mutableStateOf(state.frame.toInt().toString()) }
    var frameRateMenuOpen by remember { mutableStateOf(false) }
    LaunchedEffect(state.frame) {
        frameInput = state.frame.toInt().toString()
    }
    val commitFrame: () -> Unit = {
        state.playing = false
        frameInput.toLongOrNull()?.let { state.seek(it.toDouble()) }
        frameInput = state.frame.toInt().toString()
    }
    Row(
        Modifier.fillMaxWidth().height(42.dp).background(StudioColors.Panel).padding(horizontal = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        IconBtn(Ic.Prev, { state.playing = false; state.seek(Math.floor(state.frame) - 1) }, size = 36.dp, iconSize = 19.dp)
        IconBtn(if (state.playing) Ic.Pause else Ic.Play, { state.playing = !state.playing }, active = true, size = 38.dp, iconSize = 20.dp)
        IconBtn(Ic.Next, { state.playing = false; state.seek(Math.floor(state.frame) + 1) }, size = 36.dp, iconSize = 19.dp)
        IconBtn(Ic.Loop, { state.loop = !state.loop }, active = state.loop, size = 36.dp, iconSize = 19.dp)
        Slider(
            value = state.frame.toFloat().coerceIn(lo, hi),
            onValueChange = { state.playing = false; state.seek(Math.rint(it.toDouble())) },
            valueRange = lo..hi,
            colors = SliderDefaults.colors(
                thumbColor = StudioColors.Accent,
                activeTrackColor = StudioColors.Accent,
                inactiveTrackColor = StudioColors.PanelHigh,
            ),
            modifier = Modifier.weight(1f).padding(horizontal = 5.dp),
        )
        BasicTextField(
            value = frameInput,
            onValueChange = { value ->
                state.playing = false
                frameInput = value.filter { it.isDigit() }.take(9)
            },
            singleLine = true,
            textStyle = TextStyle(color = StudioColors.TextPrimary, fontSize = 10.sp, textAlign = TextAlign.Center),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commitFrame() }),
            modifier = Modifier.width(46.dp).height(30.dp).clip(RoundedCornerShape(7.dp))
                .background(StudioColors.PanelHigh).padding(horizontal = 3.dp, vertical = 7.dp),
        )
        Text("/ ${(doc.outPoint - 1).toInt()}", color = StudioColors.TextMuted, fontSize = 8.sp)
        IconBtn(Ic.Check, { commitFrame() }, size = 30.dp, iconSize = 16.dp, tint = StudioColors.Accent)
        Box {
            IconBtn(Ic.Settings, { frameRateMenuOpen = true }, size = 30.dp, iconSize = 16.dp)
            DropdownMenu(expanded = frameRateMenuOpen, onDismissRequest = { frameRateMenuOpen = false }) {
                listOf(24.0, 30.0, 60.0).forEach { fps ->
                    DropdownMenuItem(
                        text = {
                            Text("${fps.toInt()} fps", color = if (doc.frameRate == fps) StudioColors.Accent else StudioColors.TextPrimary)
                        },
                        onClick = {
                            state.act { setFrameRate(fps) }
                            frameRateMenuOpen = false
                        },
                    )
                }
            }
        }
    }
}
@Composable
private fun PanelHandle(state: EditorState, maxDp: Float) {
    val density = LocalDensity.current.density
    Box(
        Modifier.fillMaxWidth().height(22.dp).pointerInput(Unit) {
            detectVerticalDragGestures(onDragEnd = { state.savePanelHeight() }) { _, dy -> state.panelHeightDp = (state.panelHeightDp - dy / density).coerceIn(120f, maxDp) }
        },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.width(44.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(StudioColors.PanelHigh)) }
}

@Composable
private fun PanelTabBar(state: EditorState) {
    data class DockItem(val tab: PanelTab?, val icon: Ic, val label: String)
    val items = listOf(
        DockItem(PanelTab.TIMELINE, Ic.Timeline, tr("Timeline", "تایم‌لاین")),
        DockItem(PanelTab.EFFECTS, Ic.Effects, tr("Effects", "افکت‌ها")),
        DockItem(PanelTab.LAYERS, Ic.Layers, tr("Layers", "لایه‌ها")),
        DockItem(PanelTab.TOOLS, Ic.Tools, tr("Tools", "ابزارها")),
        DockItem(PanelTab.PROPERTIES, Ic.Settings, tr("Properties", "ویژگی‌ها")),
    )
    Row(
        Modifier.fillMaxWidth().height(54.dp).background(StudioColors.Panel)
            .padding(horizontal = 5.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            val active = (state.panel ?: PanelTab.TIMELINE) == item.tab
            Column(
                Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(10.dp))
                    .background(if (active) StudioColors.AccentSoft else Color.Transparent)
                    .clickable {
                        state.toolsDrawerOpen = item.tab == PanelTab.TOOLS
                        if (state.toolSettingsOpen && item.tab != PanelTab.PROPERTIES) state.confirmToolSettings()
                        if (item.tab == PanelTab.PROPERTIES && state.session.selection.isNotEmpty()) {
                            state.openToolSettingsForSelection()
                        } else {
                            item.tab?.let(state::updatePanel)
                        }
                    }.padding(vertical = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(item.icon, if (active) StudioColors.Accent else StudioColors.TextMuted, 18.dp)
                Text(item.label, color = if (active) StudioColors.Accent else StudioColors.TextMuted,
                    fontSize = 9.sp, maxLines = 1)
            }
        }
    }
}

/** Colour, thickness, opacity and write-on options of the freehand pen. */
@Composable
private fun PenSettingsBar(state: EditorState) {
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Swatch(state.penColor.toColor(), { picking = true }, size = 32.dp)
            Column(Modifier.weight(1f)) {
                Text("${tr("Width", "ضخامت")} ${fmt(state.penWidth.toDouble(), 0)}", color = StudioColors.TextMuted, fontSize = 11.sp)
                GestureSlider(state.penWidth, 1f..40f, {}, { state.penWidth = it }, {})
            }
            Column(Modifier.weight(1f)) {
                Text("${tr("Opacity", "شفافیت")} ${fmt(state.penOpacity.toDouble(), 0)}%", color = StudioColors.TextMuted, fontSize = 11.sp)
                GestureSlider(state.penOpacity, 10f..100f, {}, { state.penOpacity = it }, {})
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SmallButton(tr("Write-on", "نوشته‌شدن تدریجی"), { state.penWriteOn = !state.penWriteOn; state.penNextStart = null }, primary = state.penWriteOn, ic = Ic.Draw)
            if (state.penWriteOn) Column(Modifier.weight(1f)) {
                Text("${tr("Speed", "سرعت")} ${fmt(state.penSpeed.toDouble(), 0)} px/f", color = StudioColors.TextMuted, fontSize = 11.sp)
                GestureSlider(state.penSpeed, 2f..40f, {}, { state.penSpeed = it }, {})
            } else Text(tr("Each stroke is drawn gradually when on.", "وقتی روشن است هر خط به‌تدریج کشیده می‌شود."), color = StudioColors.TextMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
        }
    }
    if (picking) ColorPickerDialog(state.penColor, { state.penColor = it }, { picking = false })
}
