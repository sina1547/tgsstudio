package ir.sina.tgsstudio

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import androidx.compose.ui.platform.LocalContext
import ir.sina.tgsstudio.data.AppPrefs
import ir.sina.tgsstudio.data.ProjectInfo
import ir.sina.tgsstudio.data.ProjectStore
import ir.sina.tgsstudio.document.DocumentException
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.deepCopy
import ir.sina.tgsstudio.editor.Creator
import ir.sina.tgsstudio.editor.EditorSession
import ir.sina.tgsstudio.export.Exporter
import ir.sina.tgsstudio.parser.TgsCodec
import ir.sina.tgsstudio.ui.EditorScreen
import ir.sina.tgsstudio.ui.EditorState
import ir.sina.tgsstudio.ui.GalleryScreen
import ir.sina.tgsstudio.ui.Lang
import ir.sina.tgsstudio.ui.WithLanguage

private const val MAX_XML_IMPORT_BYTES = 32 * 1024 * 1024
private const val MAX_TGS_IMPORT_BYTES = 64 * 1024 * 1024
private const val MAX_PROJECT_ARCHIVE_IMPORT_BYTES = 256 * 1024 * 1024

internal fun readBoundedImportBytes(input: java.io.InputStream, maxBytes: Int): ByteArray {
    require(maxBytes > 0) { "Import byte limit must be positive." }
    val output = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
    val buffer = ByteArray(64 * 1024)
    var total = 0L
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        if (count == 0) {
            val single = input.read()
            if (single < 0) break
            total++
            require(total <= maxBytes.toLong()) { "Imported file exceeds the configured import limit." }
            output.write(single)
            continue
        }
        total += count
        require(total <= maxBytes.toLong()) { "Imported file exceeds the configured import limit." }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}
private fun retainExternalImageUriPermissions(context: Context, document: LottieDocument) {
    document.root.arr("assets")?.items?.filterIsInstance<JsonObj>()?.forEach { asset ->
        val source = asset.string("sinaImagePath") ?: return@forEach
        if (source.startsWith("content://", ignoreCase = true)) {
            // SAF grants may be persistable; providers that do not offer that grant are handled
            // by the renderer's bounded ContentResolver read and a non-fatal missing-image result.
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    Uri.parse(source),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
    }
}

/**
 * Makes external still-image assets self-contained for portable Lottie/TGS export.
 * The editor's source document is never mutated. Missing or inaccessible media fails
 * the export explicitly instead of producing a package that silently drops its images.
 */
internal suspend fun embedExternalImageAssets(context: Context, document: LottieDocument): LottieDocument =
    withContext(Dispatchers.IO) {
        val root = document.root.deepCopy() as JsonObj
        val assets = root.arr("assets")?.items?.filterIsInstance<JsonObj>().orEmpty()
        var totalBytes = 0L
        for (asset in assets) {
            val embedded = asset.string("p").orEmpty()
            if (embedded.startsWith("data:image/") && embedded.contains(";base64,")) continue
            val source = asset.string("sinaImagePath")?.takeIf { it.isNotBlank() }
                ?: embedded.takeIf { it.startsWith("content://") || it.startsWith("file://") || it.startsWith("/") }
                ?: continue
            val bytes = runCatching {
                val input = if (source.startsWith("content://", ignoreCase = true)) {
                    context.contentResolver.openInputStream(Uri.parse(source))
                } else {
                    File(source.removePrefix("file://")).inputStream()
                } ?: error("External image source is unavailable.")
                input.use { stream ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    var size = 0L
                    while (true) {
                        val count = stream.read(buffer)
                        if (count < 0) break
                        size += count
                        require(size <= 32L * 1024L * 1024L) { "External image exceeds the 32 MB export limit." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
            }.getOrElse { error ->
                throw IllegalStateException("Could not package image asset " + asset.string("id").orEmpty() + ": " + (error.message ?: error.javaClass.simpleName), error)
            }
            totalBytes += bytes.size
            require(totalBytes <= 64L * 1024L * 1024L) { "External images exceed the 64 MB total export budget." }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "External image asset is not a valid raster image." }
            val uri = if (source.startsWith("content://")) Uri.parse(source) else null
            val extension = source.substringBefore('?').substringAfterLast('.', "").lowercase()
            val mime = (uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() } ?: when (extension) {
                "png" -> "image/png"
                "webp" -> "image/webp"
                "jpg", "jpeg" -> "image/jpeg"
                else -> null
            })?.let { if (it == "image/jpg") "image/jpeg" else it }
            require(mime != null && mime in setOf("image/png", "image/jpeg", "image/webp")) { "Unsupported external image format: " + (mime ?: extension) }
            asset.putString("p", "data:" + mime + ";base64," + Base64.encodeToString(bytes, Base64.NO_WRAP))
            asset.putInt("e", 1)
            asset.fields.remove("sinaImagePath")
        }
        LottieDocument(root)
    }

@Composable
fun StudioApp(onThemeChange: (String) -> Unit, onAccentChange: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { AppPrefs(context) }
    val store = remember { ProjectStore(context) }
    val exportScope = rememberCoroutineScope()
    var setting by remember { mutableStateOf(prefs.languageSetting) }
    val lang = remember(setting) { prefs.language() }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var pendingExport by remember { mutableStateOf<Pair<ProjectInfo, String>?>(null) }

    fun toast(fa: String, en: String) = Toast.makeText(context, if (lang == Lang.FA) fa else en, Toast.LENGTH_LONG).show()

    fun open(info: ProjectInfo) {
        runCatching { store.load(info.id) }
            .onSuccess { doc -> editor = EditorState(info.id, info.name, EditorSession(doc), prefs) }
            .onFailure { toast("پروژه باز نشد", "Couldn't open this project") }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var imported = 0
        var first: ProjectInfo? = null
        var failed = 0
        uris.forEach { uri ->
            runCatching {
                val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: "Imported.tgs"
                val maxBytes = when {
                    displayName.endsWith(".xml", ignoreCase = true) -> MAX_XML_IMPORT_BYTES
                    displayName.endsWith(".tgsproj", ignoreCase = true) -> MAX_PROJECT_ARCHIVE_IMPORT_BYTES
                    else -> MAX_TGS_IMPORT_BYTES
                }
                val bytes = context.contentResolver.openInputStream(uri)?.use {
                    readBoundedImportBytes(it, maxBytes)
                } ?: error("Selected file cannot be opened.")
                val name = displayName.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: "Imported"
                when {
                    displayName.endsWith(".tgsproj", ignoreCase = true) -> store.importProjectArchive(bytes)
                    displayName.endsWith(".xml", ignoreCase = true) -> {
                        val result = AlightMotionXmlImporter.parse(bytes, name)
                        retainExternalImageUriPermissions(context, result.document)
                        val info = store.create(result.document, result.document.name ?: name)
                        val fontNote = result.fontWarnings.takeIf { it.isNotEmpty() }?.joinToString(", ")
                        toast(
                            "XML وارد شد: ${result.importedLayers} لایه؛ ${result.skippedLayers} لایه پشتیبانی‌نشده؛ ${result.skippedEffects} افکت تبدیل‌نشده؛ ${result.skippedMedia} رسانهٔ وابسته" + (fontNote?.let { "؛ فونت‌های بدون فایل: $it" } ?: ""),
                            "XML imported: ${result.importedLayers} layers; ${result.skippedLayers} unsupported layers; ${result.skippedEffects} effects not converted; ${result.skippedMedia} external media layers" + (fontNote?.let { "; font files not embedded: $it" } ?: ""),
                        )
                        info
                    }
                    else -> {
                        val doc = TgsCodec.read(bytes)
                        doc.name = name
                        store.create(doc, name)
                    }
                }
            }.onSuccess { info ->
                if (first == null) first = info
                imported++
            }.onFailure { failed++ }
        }
        refresh++
        first?.let(::open)
        if (failed > 0) toast("$imported فایل وارد شد؛ $failed فایل نامعتبر بود", "$imported imported; $failed file(s) could not be opened")
        else toast("$imported فایل وارد شد", "$imported file(s) imported")
    }

    val xmlImporter = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        var imported = 0
        var first: ProjectInfo? = null
        val failures = mutableListOf<String>()
        uris.forEach { uri ->
            runCatching {
                val displayName = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                } ?: "AlightMotion.xml"
                val bytes = context.contentResolver.openInputStream(uri)?.use {
                    readBoundedImportBytes(it, MAX_XML_IMPORT_BYTES)
                } ?: error("فایل قابل خواندن نیست")
                val name = displayName.substringBeforeLast('.').takeIf { it.isNotBlank() } ?: "Alight Motion"
                val result = AlightMotionXmlImporter.parse(bytes, name)
                retainExternalImageUriPermissions(context, result.document)
                store.create(result.document, result.document.name ?: name)
            }.onSuccess { info ->
                if (first == null) first = info
                imported++
            }.onFailure { error ->
                failures += (error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName)
            }
        }
        if (imported > 0) {
            refresh++
            first?.let(::open)
        }
        if (failures.isEmpty()) {
            toast("$imported پروژه XML وارد شد", "$imported XML project(s) imported")
        } else {
            val detail = failures.first().take(360)
            toast(
                "$imported پروژه وارد شد؛ ${failures.size} خطا: $detail",
                "$imported imported; ${failures.size} failed: $detail",
            )
        }
    }

    val projectExportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val pending = pendingExport
        pendingExport = null
        if (uri != null && pending != null) {
            val (project, format) = pending
            exportScope.launch {
                val success = runCatching {
                    val bytes = withContext(Dispatchers.IO) {
                        val source = store.load(project.id)
                        when (format) {
                            "project" -> store.exportProjectArchive(project.id)
                            "tgs" -> Exporter.tgs(source)
                            "json" -> Exporter.lottieJson(embedExternalImageAssets(context, source)).toByteArray(Charsets.UTF_8)
                            "svg" -> Exporter.svgFrame(source, 0.0).toByteArray(Charsets.UTF_8)
                            "xml" -> AlightMotionXmlExporter.export(source)
                            else -> error("Unsupported export format")
                        }
                    }
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("no output stream")
                    }
                }.isSuccess
                if (success) toast("خروجی ذخیره شد", "Export saved")
                else toast("ذخیره خروجی ناموفق بود", "Export failed")
            }
        }
    }

    fun exportProject(project: ProjectInfo, format: String) {
        pendingExport = project to format
        val extension = when (format) {
            "project" -> "tgsproj"
            "tgs" -> "tgs"
            "json" -> "json"
            "svg" -> "svg"
            "xml" -> "xml"
            else -> "bin"
        }
        projectExportLauncher.launch("${project.name}.$extension")
    }

    WithLanguage(lang) {
        val ed = editor
        if (ed == null) {
            GalleryScreen(
                store, refresh, setting,
                onOpen = ::open,
                onNew = { name, width, height, fps, background -> val doc = Creator.blankDocument(name, width, height, fps, background); open(store.create(doc, name)) },
                onImport = { importer.launch(arrayOf("application/xml", "text/xml", "application/json", "application/gzip", "application/octet-stream", "*/*")) },
                onImportXml = { xmlImporter.launch(arrayOf("application/xml", "text/xml", "text/plain", "*/*")) },
                onRename = { p, n -> store.rename(p.id, n); refresh++ },
                onDelete = { p -> store.delete(p.id); refresh++ },
                onDeleteSelected = { selected -> store.deleteMany(selected.map { it.id }.toSet()); refresh++ },
                onDuplicate = { p -> if (store.duplicate(p.id) != null) refresh++ else toast("کپی پروژه ناموفق بود", "Couldn't duplicate project") },
                onExport = ::exportProject,
                onLanguage = { s -> prefs.languageSetting = s; setting = s },
                themeSetting = prefs.themeSetting, accent = prefs.themeAccent,
                onThemeChange = onThemeChange, onAccentChange = onAccentChange,
            )
        } else {
            EditorScreen(ed, store, lang) { editor = null; refresh++ }
        }
    }
}
