package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ir.sina.tgsstudio.BuildConfig
import ir.sina.tgsstudio.document.LottieDocument
import ir.sina.tgsstudio.export.Exporter
import ir.sina.tgsstudio.export.Issue
import ir.sina.tgsstudio.export.Severity
import ir.sina.tgsstudio.export.Validator
import java.util.Locale

@Composable
private fun DialogTitle(text: String) = Text(text, color = StudioColors.TextPrimary)

@Composable
fun issueText(i: Issue): String = when (i.code) {
    "canvas_size" -> tr("Canvas is ${i.detail}; Telegram needs 512×512.", "اندازهٔ بوم ${i.detail} است؛ تلگرام ۵۱۲×۵۱۲ می‌خواهد.")
    "frame_rate_30" -> tr("Frame rate is 30 fps; Telegram's page asks for 60 fps.", "نرخ فریم ۳۰ است؛ صفحهٔ تلگرام ۶۰ فریم بر ثانیه می‌خواهد.")
    "prohibited" -> tr("Not allowed by Telegram: ${i.detail}.", "تلگرام اجازه نمی‌دهد: ${i.detail}.")
    "keyframe_no_easing" -> tr("A keyframe has no easing handles (${i.detail}); it would be ignored.", "یک کیفریم دستگیرهٔ easing ندارد (${i.detail})؛ نادیده گرفته می‌شود.")
    "keyframe_last_easing" -> tr("The last keyframe must not have easing handles (${i.detail}).", "کیفریمِ آخر نباید دستگیرهٔ easing داشته باشد (${i.detail}).")
    "duration" -> tr("Duration is ${i.detail} s; the maximum is 3 s.", "مدت ${i.detail} ثانیه است؛ حداکثر ۳ ثانیه.")
    "frame_rate" -> tr("Frame rate is ${i.detail}; use 30 or 60 fps.", "نرخ فریم ${i.detail} است؛ ۳۰ یا ۶۰ فریم بر ثانیه استفاده کنید.")
    "file_size" -> tr("Compressed size is ${i.detail}; the limit is 64 KB.", "حجم فشرده ${i.detail} است؛ سقف ۶۴ کیلوبایت.")
    "empty_range" -> tr("The animation has no frames (${i.detail}).", "انیمیشن فریمی ندارد (${i.detail}).")
    "duplicate_layer_index" -> tr("Two layers share the same index (${i.detail}).", "دو لایه شمارهٔ یکسان دارند (${i.detail}).")
    "missing_parent" -> tr("Layer ${i.detail} points to a parent that doesn't exist.", "لایهٔ ${i.detail} به والدی اشاره می‌کند که وجود ندارد.")
    "parent_cycle" -> tr("Layer ${i.detail} is its own ancestor.", "لایهٔ ${i.detail} والدِ خودش است.")
    "layer_range" -> tr("Layer ${i.detail} ends before it starts.", "لایهٔ ${i.detail} پیش از شروع تمام می‌شود.")
    "missing_precomp" -> tr("Missing precomp ${i.detail}.", "پیش‌ترکیب ${i.detail} پیدا نشد.")
    "keyframes_unsorted" -> tr("Keyframes are out of order at ${i.detail}.", "کیفریم‌ها در ${i.detail} ترتیب ندارند.")
    "bad_keyframe" -> tr("A keyframe is invalid at ${i.detail}.", "یک کیفریم در ${i.detail} نامعتبر است.")
    "unsupported" -> tr("Telegram may reject or ignore: ${i.detail}.", "تلگرام ممکن است این را رد یا نادیده بگیرد: ${i.detail}.")
    "outside_canvas" -> tr("Some content leaves the canvas.", "بخشی از محتوا بیرون از بوم است.")
    "layer_without_index" -> tr("Layer ${i.detail} has no index.", "لایهٔ ${i.detail} شماره ندارد.")
    else -> i.code
}

// TGS payload is gzip-compressed, but its document filename must remain .tgs. Avoid application/gzip because some SAF providers append .gz.
enum class ExportKind(val mime: String, val ext: String) { TGS("application/octet-stream", "tgs"), JSON("application/json", "json"), SVG("image/svg+xml", "svg"), MP4("video/mp4", "mp4"), GIF("image/gif", "gif"), WEBM("video/webm", "webm"), WEBP("image/webp", "webp"); val animated: Boolean get() = this == MP4 || this == GIF || this == WEBM || this == WEBP }

/** Checks the document against Telegram's sticker limits, shows every problem, and lets the user export anyway. */
@Composable
fun ExportDialog(
    doc: LottieDocument,
    onExport: (ExportKind) -> Unit,
    onExportAnimation: (ExportKind, AnimationExportSettings) -> Unit,
    hasSelectedLayer: Boolean,
    selectedLayerName: String?,
    onExportSelected: (ExportKind) -> Unit,
    onDismiss: () -> Unit,
) {
    var chooseSelected by remember { mutableStateOf(false) }
    var configuringAnimation by remember { mutableStateOf(false) }
    var pendingAnimationKind by remember { mutableStateOf(ExportKind.MP4) }
    var animationSettings by remember { mutableStateOf(AnimationExportSettings()) }
    fun configureAnimation(kind: ExportKind) {
        pendingAnimationKind = kind
        animationSettings = AnimationExportSettings(maxDimension = if (kind == ExportKind.MP4) 1920 else 512)
        configuringAnimation = true
    }
    val issues = remember { Validator.validate(doc) }
    val repairs = remember { Exporter.repairReport(doc) }
    val size = remember { Exporter.tgsSize(doc) }
    val errors = issues.count { it.severity == Severity.ERROR }

    if (configuringAnimation) {
        AnimationExportSettingsDialog(
            kind = pendingAnimationKind,
            settings = animationSettings,
            onSettingsChange = { animationSettings = it },
            onConfirm = { onExportAnimation(pendingAnimationKind, animationSettings.normalized()) },
            onDismiss = { configuringAnimation = false },
        )
    } else if (chooseSelected) {
        AlertDialog(
            onDismissRequest = { chooseSelected = false },
            containerColor = StudioColors.Panel,
            title = { DialogTitle(tr("Export selected layer", "خروجی از لایه انتخاب‌شده")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(selectedLayerName ?: tr("Selected layer", "لایه انتخاب‌شده"), color = StudioColors.TextMuted, fontSize = 12.sp)
                    SmallButton("TGS", { onExportSelected(ExportKind.TGS) }, primary = true, ic = Ic.Export)
                    SmallButton("Lottie JSON", { onExportSelected(ExportKind.JSON) })
                    SmallButton(tr("SVG (current frame)", "SVG (فریم فعلی)"), { onExportSelected(ExportKind.SVG) })
                }
            },
            confirmButton = { TextButton({ chooseSelected = false }) { Text(tr("Back", "بازگشت"), color = StudioColors.Accent) } },
        )
    } else {
        AlertDialog(
            onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
            title = { DialogTitle(tr("Export", "خروجی")) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("TGS size: ${String.format(Locale.US, "%.1f", size / 1024.0)} KB of 64 KB", "حجم TGS: ${String.format(Locale.US, "%.1f", size / 1024.0)} از ۶۴ کیلوبایت"), color = if (size > Validator.MAX_BYTES) StudioColors.Danger else StudioColors.TextPrimary, fontSize = 14.sp)
                    if (repairs.any) Text(
                        tr("Fixed automatically in the exported file: ${repairs.keyframeListsRepaired} keyframe list(s), ${repairs.starsConverted} star/polygon shape(s) turned into paths.", "در فایل خروجی خودکار اصلاح شد: ${repairs.keyframeListsRepaired} فهرست کیفریم، ${repairs.starsConverted} ستاره/چندضلعی به مسیر تبدیل شد."),
                        color = StudioColors.TextMuted, fontSize = 12.sp,
                    )
                    if (issues.isEmpty()) Text(tr("✓ Meets Telegram's sticker limits.", "✓ با محدودیت‌های استیکر تلگرام سازگار است."), color = StudioColors.Green, fontSize = 14.sp)
                    else issues.forEach { i ->
                        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Dot(if (i.severity == Severity.ERROR) StudioColors.Danger else StudioColors.Warning, 9.dp)
                            Text(issueText(i), color = StudioColors.TextPrimary, fontSize = 13.sp)
                        }
                    }
                    if (errors > 0) Text(tr("Telegram will probably reject this file. You can still export it.", "تلگرام احتمالاً این فایل را نمی‌پذیرد. باز هم می‌توانید خروجی بگیرید."), color = StudioColors.TextMuted, fontSize = 12.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                        SmallButton("TGS", { onExport(ExportKind.TGS) }, primary = errors == 0, ic = Ic.Export)
                        SmallButton("Lottie JSON", { onExport(ExportKind.JSON) })
                        SmallButton(tr("SVG (frame)", "SVG (فریم)"), { onExport(ExportKind.SVG) })
                    }
                    Text(tr("Animation exports", "خروجی‌های متحرک"), color = StudioColors.TextPrimary, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("MP4", { configureAnimation(ExportKind.MP4) }, ic = Ic.Export)
                        SmallButton("GIF", { configureAnimation(ExportKind.GIF) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("WebM · α", { configureAnimation(ExportKind.WEBM) })
                        SmallButton("WebP · α", { configureAnimation(ExportKind.WEBP) })
                    }
                    Text(
                        tr("MP4 is opaque. GIF supports only on/off transparency, so soft edges may look jagged. WebM (VP9) and animated WebP retain alpha transparency.",
                           "MP4 پس‌زمینهٔ شفاف ندارد. شفافیت GIF فقط صفر و یک است و ممکن است لبه‌ها دندانه‌دار شوند. WebM (VP9) و WebP متحرک کانال آلفا را حفظ می‌کنند."),
                        color = StudioColors.TextMuted, fontSize = 11.sp,
                    )
                    SmallButton(
                        tr("Export selected layer…", "خروجی از لایه انتخاب‌شده…"),
                        { chooseSelected = true },
                        enabled = hasSelectedLayer,
                    )
                }
            },
            confirmButton = { TextButton(onDismiss) { Text(tr("Close", "بستن"), color = StudioColors.Accent) } },
        )
    }
}

/** Per-format animation export controls. Values are applied only to the selected output. */
@Composable
private fun AnimationExportSettingsDialog(
    kind: ExportKind,
    settings: AnimationExportSettings,
    onSettingsChange: (AnimationExportSettings) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val title = when (kind) {
        ExportKind.MP4 -> "MP4"
        ExportKind.GIF -> "GIF"
        ExportKind.WEBM -> "WebM · VP9"
        else -> "Animated WebP"
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioColors.Panel,
        title = { DialogTitle(tr("$title export settings", "تنظیمات خروجی $title")) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(tr("Common", "عمومی"), color = StudioColors.Accent, fontSize = 12.sp)
                OutlinedTextField(
                    value = settings.fps.toString(),
                    onValueChange = { onSettingsChange(settings.copy(fps = it.filter(Char::isDigit).take(2).toIntOrNull()?.coerceIn(0, 60) ?: 0)) },
                    label = { Text(tr("FPS (0 = source)", "فریم بر ثانیه (۰ = منبع)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = settings.maxDimension.toString(),
                    onValueChange = { onSettingsChange(settings.copy(maxDimension = it.filter(Char::isDigit).take(4).toIntOrNull()?.coerceIn(0, 2048) ?: 0)) },
                    label = { Text(tr("Maximum edge in pixels (0 = auto)", "حداکثر ضلع پیکسل (۰ = خودکار)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                when (kind) {
                    ExportKind.MP4 -> {
                        Text(tr("Video codec", "کدک ویدئو"), color = StudioColors.TextMuted, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallButton("H.264", { onSettingsChange(settings.copy(mp4Codec = "h264")) }, primary = settings.mp4Codec == "h264")
                            SmallButton("H.265 / HEVC", { onSettingsChange(settings.copy(mp4Codec = "h265")) }, primary = settings.mp4Codec == "h265")
                        }
                        OutlinedTextField(
                            value = settings.mp4Crf.toString(),
                            onValueChange = { onSettingsChange(settings.copy(mp4Crf = it.filter(Char::isDigit).take(2).toIntOrNull()?.coerceIn(10, 35) ?: settings.mp4Crf)) },
                            label = { Text(tr("Quality CRF (10 = highest)", "کیفیت CRF (۱۰ = بالاترین)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(tr("H.265 is used only when an HEVC encoder is available; it will not silently switch to H.264.", "کدک H.265 فقط در صورت وجود انکودر HEVC استفاده می‌شود و بی‌صدا به H.264 تغییر نمی‌کند."), color = StudioColors.TextMuted, fontSize = 11.sp)
                    }
                    ExportKind.GIF -> OutlinedTextField(
                        value = settings.gifColors.toString(),
                        onValueChange = { onSettingsChange(settings.copy(gifColors = it.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(16, 256) ?: settings.gifColors)) },
                        label = { Text(tr("Palette colors (16–256)", "تعداد رنگ پالت (۱۶ تا ۲۵۶)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ExportKind.WEBM -> {
                        OutlinedTextField(
                            value = settings.webmCrf.toString(),
                            onValueChange = { onSettingsChange(settings.copy(webmCrf = it.filter(Char::isDigit).take(2).toIntOrNull()?.coerceIn(10, 50) ?: settings.webmCrf)) },
                            label = { Text(tr("VP9 quality CRF (10–50)", "کیفیت VP9 یا CRF (۱۰ تا ۵۰)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = (settings.webmTargetBytes / 1024).toString(),
                            onValueChange = { onSettingsChange(settings.copy(webmTargetBytes = (it.filter(Char::isDigit).take(5).toIntOrNull() ?: 256).coerceIn(0, 10240) * 1024)) },
                            label = { Text(tr("Target size in KB (256 = under 256 KB)", "حجم هدف برحسب کیلوبایت (۲۵۶ = زیر ۲۵۶ کیلوبایت)")) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(tr("The encoder retries with stronger compression and lower resolution, then verifies the actual file size and alpha channel.", "انکودر با فشرده‌سازی بیشتر و وضوح کمتر دوباره تلاش می‌کند و سپس حجم واقعی و کانال شفافیت را بررسی می‌کند."), color = StudioColors.TextMuted, fontSize = 11.sp)
                    }
                    ExportKind.WEBP -> OutlinedTextField(
                        value = settings.webpQuality.toString(),
                        onValueChange = { onSettingsChange(settings.copy(webpQuality = it.filter(Char::isDigit).take(3).toIntOrNull()?.coerceIn(1, 100) ?: settings.webpQuality)) },
                        label = { Text(tr("WebP quality (1–100)", "کیفیت WebP (۱ تا ۱۰۰)")) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    else -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(tr("Choose file", "انتخاب محل ذخیره"), color = StudioColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Back", "بازگشت"), color = StudioColors.TextMuted) }
        },
    )
}

/** Changes the actual composition dimensions, not only the viewport zoom. */
@Composable
fun CanvasSizeDialog(
    currentWidth: Int,
    currentHeight: Int,
    onApply: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var widthText by remember(currentWidth, currentHeight) { mutableStateOf(currentWidth.toString()) }
    var heightText by remember(currentWidth, currentHeight) { mutableStateOf(currentHeight.toString()) }
    var lockRatio by remember { mutableStateOf(false) }
    val ratio = currentWidth.toDouble() / currentHeight.coerceAtLeast(1)
    val width = normalizeNumber(widthText).toIntOrNull()
    val height = normalizeNumber(heightText).toIntOrNull()
    val valid = width != null && height != null && width in 1..8192 && height in 1..8192

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioColors.Panel,
        title = { DialogTitle(tr("Canvas size", "اندازه بوم")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    tr("Set the composition dimensions in pixels. This changes the document and its exports.", "ابعاد سند را برحسب پیکسل تنظیم کنید. این تغییر روی خود سند و خروجی‌ها اعمال می‌شود."),
                    color = StudioColors.TextMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = widthText,
                    onValueChange = { input ->
                        widthText = normalizeNumber(input).filter { it.isDigit() }.take(4)
                        val parsed = widthText.toIntOrNull()
                        if (lockRatio && parsed != null && ratio.isFinite()) heightText = (parsed / ratio).toInt().coerceIn(1, 8192).toString()
                    },
                    label = { Text(tr("Width (px)", "عرض (پیکسل)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = heightText,
                    onValueChange = { input ->
                        heightText = normalizeNumber(input).filter { it.isDigit() }.take(4)
                        val parsed = heightText.toIntOrNull()
                        if (lockRatio && parsed != null && ratio.isFinite()) widthText = (parsed * ratio).toInt().coerceIn(1, 8192).toString()
                    },
                    label = { Text(tr("Height (px)", "ارتفاع (پیکسل)")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = lockRatio, onCheckedChange = { lockRatio = it })
                    Text(tr("Lock aspect ratio", "قفل نسبت تصویر"), color = StudioColors.TextPrimary, fontSize = 13.sp)
                }
                if (!valid) Text(tr("Enter dimensions from 1 to 8192 pixels.", "ابعاد باید بین ۱ تا ۸۱۹۲ پیکسل باشند."), color = StudioColors.Danger, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { if (width != null && height != null) onApply(width, height) }) {
                Text(tr("Apply", "اعمال"), color = StudioColors.Accent)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
    )
}


/** One place for composition size, workspace mode, guides and composition background. */
@Composable
fun CanvasWorkspaceDialog(
    currentWidth: Int,
    currentHeight: Int,
    showGrid: Boolean,
    showRulers: Boolean,
    snapToGrid: Boolean,
    gridSpacing: Float,
    backgroundHex: String?,
    workspace: Workspace,
    onApply: (Int, Int, Boolean, Boolean, Boolean, Float, String?, Workspace) -> Unit,
    onDismiss: () -> Unit,
) {
    var widthText by remember(currentWidth, currentHeight) { mutableStateOf(currentWidth.toString()) }
    var heightText by remember(currentWidth, currentHeight) { mutableStateOf(currentHeight.toString()) }
    var lockRatio by remember { mutableStateOf(false) }
    var grid by remember(showGrid) { mutableStateOf(showGrid) }
    var rulers by remember(showRulers) { mutableStateOf(showRulers) }
    var snap by remember(snapToGrid) { mutableStateOf(snapToGrid) }
    var spacingText by remember(gridSpacing) { mutableStateOf(gridSpacing.toInt().toString()) }
    var selectedWorkspace by remember(workspace) { mutableStateOf(workspace) }
    var backgroundChoice by remember(backgroundHex) {
        mutableStateOf(backgroundHex?.removePrefix("#")?.uppercase() ?: "TRANSPARENT")
    }
    var customBackground by remember(backgroundHex) {
        mutableStateOf(backgroundHex?.removePrefix("#")?.uppercase() ?: "FFFFFF")
    }
    val ratio = currentWidth.toDouble() / currentHeight.coerceAtLeast(1)
    val width = normalizeNumber(widthText).toIntOrNull()
    val height = normalizeNumber(heightText).toIntOrNull()
    val spacing = normalizeNumber(spacingText).toFloatOrNull()
    val bg = when (backgroundChoice) {
        "TRANSPARENT" -> null
        "CUSTOM" -> normalizeNumber(customBackground).removePrefix("#").uppercase()
        else -> backgroundChoice
    }
    val valid = width != null && height != null && width in 1..8192 && height in 1..8192 &&
        spacing != null && spacing in 5f..500f &&
        (bg == null || bg.matches(Regex("^[0-9A-F]{6}$")))

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioColors.Panel,
        title = { DialogTitle(tr("Canvas & workspace", "محیط کار و بوم")) },
        text = {
            Column(
                Modifier.heightIn(max = 470.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(tr("Canvas dimensions", "ابعاد بوم"), color = StudioColors.TextPrimary, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = widthText,
                        onValueChange = { input ->
                            widthText = normalizeNumber(input).filter { it.isDigit() }.take(4)
                            val parsed = widthText.toIntOrNull()
                            if (lockRatio && parsed != null && ratio.isFinite()) {
                                heightText = (parsed / ratio).toInt().coerceIn(1, 8192).toString()
                            }
                        },
                        label = { Text(tr("Width", "عرض")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = heightText,
                        onValueChange = { input ->
                            heightText = normalizeNumber(input).filter { it.isDigit() }.take(4)
                            val parsed = heightText.toIntOrNull()
                            if (lockRatio && parsed != null && ratio.isFinite()) {
                                widthText = (parsed * ratio).toInt().coerceIn(1, 8192).toString()
                            }
                        },
                        label = { Text(tr("Height", "ارتفاع")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = lockRatio, onCheckedChange = { lockRatio = it })
                    Text(tr("Lock aspect ratio", "قفل نسبت تصویر"), color = StudioColors.TextPrimary, fontSize = 12.sp)
                }
                Text(tr("Workspace", "محیط کاری"), color = StudioColors.TextPrimary, fontSize = 13.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(
                        Workspace.DESIGN to tr("Design", "طراحی"),
                        Workspace.ANIMATION to tr("Animation", "انیمیشن"),
                        Workspace.ADVANCED to tr("Advanced", "پیشرفته"),
                    ).forEach { (value, label) ->
                        TextButton(onClick = { selectedWorkspace = value }) {
                            Text(label, color = if (selectedWorkspace == value) StudioColors.Accent else StudioColors.TextMuted, fontSize = 11.sp)
                        }
                    }
                }
                Text(tr("Canvas guides", "راهنماهای بوم"), color = StudioColors.TextPrimary, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = grid, onCheckedChange = { grid = it })
                    Text(tr("Grid", "شبکه"), color = StudioColors.TextPrimary, fontSize = 12.sp)
                    Checkbox(checked = rulers, onCheckedChange = { rulers = it })
                    Text(tr("Rulers", "خط‌کش"), color = StudioColors.TextPrimary, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = snap, onCheckedChange = { snap = it })
                    Text(tr("Snap to grid", "چسبیدن به شبکه"), color = StudioColors.TextPrimary, fontSize = 12.sp)
                    OutlinedTextField(
                        value = spacingText,
                        onValueChange = { spacingText = normalizeNumber(it).filter(Char::isDigit).take(3) },
                        label = { Text(tr("Grid px", "فاصله شبکه")) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                Text(tr("Composition background", "پس‌زمینه کامپوزیشن"), color = StudioColors.TextPrimary, fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    listOf(
                        "TRANSPARENT" to tr("Transparent", "شفاف"),
                        "000000" to tr("Black", "مشکی"),
                        "FFFFFF" to tr("White", "سفید"),
                        "808080" to tr("Gray", "خاکستری"),
                        "00CFA8" to tr("Turquoise", "فیروزه‌ای"),
                    ).chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            row.forEach { (value, label) ->
                                TextButton(onClick = { backgroundChoice = value }) {
                                    Text(label, color = if (backgroundChoice == value) StudioColors.Accent else StudioColors.TextMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = customBackground,
                    onValueChange = {
                        customBackground = it.filter { ch -> ch.isDigit() || ch.lowercaseChar() in 'a'..'f' }.take(6).uppercase()
                        backgroundChoice = "CUSTOM"
                    },
                    label = { Text(tr("Custom HEX (RRGGBB)", "رنگ سفارشی HEX")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!valid) {
                    Text(
                        tr("Check dimensions (1–8192), grid spacing (5–500) and HEX color (6 digits).", "ابعاد، فاصله شبکه یا کد رنگ HEX را بررسی کنید."),
                        color = StudioColors.Danger,
                        fontSize = 11.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    if (width != null && height != null && spacing != null) {
                        onApply(width, height, grid, rulers, snap, spacing, bg, selectedWorkspace)
                    }
                },
            ) { Text(tr("Apply", "اعمال"), color = StudioColors.Accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) }
        },
    )
}

@Composable
fun SettingsDialog(current: String, onChange: (String) -> Unit, currentTheme: String, onThemeChange: (String) -> Unit, accent: String, onAccentChange: (String) -> Unit, onDismiss: () -> Unit) {
    var themeMenuExpanded by remember { mutableStateOf(false) }
    val themeOptions = listOf(
        "dark" to tr("Dark", "تیره"),
        "light" to tr("Light", "روشن"),
        "neon" to "Neon",
        "custom" to tr("Custom", "سفارشی"),
    )
    val selectedTheme = themeOptions.firstOrNull { it.first == currentTheme }?.second
        ?: tr("Dark", "تیره")

    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { DialogTitle(tr("Settings", "تنظیمات")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Language", "زبان"), color = StudioColors.TextMuted, fontSize = 13.sp)
                listOf("system" to tr("System default", "پیش‌فرض سیستم"), "fa" to "فارسی", "en" to "English").forEach { (code, label) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (current == code) StudioColors.AccentSoft else StudioColors.PanelRaised)
                            .clickable { onChange(code) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) { Text(label, color = StudioColors.TextPrimary, modifier = Modifier.weight(1f)); if (current == code) Icon(Ic.Check, Color.White, 18.dp) }
                }
                Text(tr("Workspace theme", "تم محیط"), color = StudioColors.TextMuted, fontSize = 13.sp)
                Box(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(StudioColors.PanelRaised)
                            .clickable { themeMenuExpanded = true }
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("Theme", "پوسته"), color = StudioColors.TextPrimary, modifier = Modifier.weight(1f))
                        Text(selectedTheme, color = StudioColors.Accent, fontSize = 13.sp)
                        Text("  ▾", color = StudioColors.TextMuted, fontSize = 14.sp)
                    }
                    DropdownMenu(
                        expanded = themeMenuExpanded,
                        onDismissRequest = { themeMenuExpanded = false },
                    ) {
                        themeOptions.forEach { (code, label) ->
                            DropdownMenuItem(
                                text = { Text(label, color = StudioColors.TextPrimary) },
                                leadingIcon = { if (currentTheme == code) Icon(Ic.Check, StudioColors.Accent, 18.dp) },
                                onClick = { onThemeChange(code); themeMenuExpanded = false },
                            )
                        }
                    }
                }
                if (currentTheme == "custom") {
                    OutlinedTextField(
                        value = accent,
                        onValueChange = { value ->
                            val clean = value.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6)
                            onAccentChange(clean)
                        },
                        label = { Text(tr("Custom accent HEX", "رنگ تأکیدی HEX")) },
                        singleLine = true,
                    )
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Done", "تأیید"), color = StudioColors.Accent) } },
    )
}

@Composable
fun AboutDialog(onDismiss: () -> Unit) {
    val uriHandler = LocalUriHandler.current
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { DialogTitle("SINA TGS Studio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(tr("Version ${BuildConfig.VERSION_NAME}", "نسخهٔ ${BuildConfig.VERSION_NAME}"), color = StudioColors.TextMuted)
                Text(tr("An offline editor for Telegram animated stickers (TGS). Everything runs on your phone; no account or internet is needed.", "ویرایشگر آفلاین استیکرهای متحرک تلگرام (TGS). همه‌چیز روی گوشی شما اجرا می‌شود؛ حساب کاربری یا اینترنت لازم نیست."), color = StudioColors.TextPrimary, fontSize = 14.sp)
                Text(
                    "✉  sinalatifi1547@gmail.com",
                    color = StudioColors.Accent,
                    modifier = androidx.compose.ui.Modifier.clickable { uriHandler.openUri("mailto:sinalatifi1547@gmail.com") },
                )
                Text(
                    "Telegram  @sinalatifi1",
                    color = StudioColors.Accent,
                    modifier = androidx.compose.ui.Modifier.clickable { uriHandler.openUri("https://t.me/sinalatifi1") },
                )
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Close", "بستن"), color = StudioColors.Accent) } },
    )
}

@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, extra: Pair<String, () -> Unit>? = null) {
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { DialogTitle(title) }, text = { Text(text, color = StudioColors.TextPrimary, fontSize = 14.sp) },
        confirmButton = { TextButton(onConfirm) { Text(confirm, color = StudioColors.Accent) } },
        dismissButton = {
            Row {
                extra?.let { (label, act) -> TextButton(act) { Text(label, color = StudioColors.Danger) } }
                TextButton(onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) }
            }
        },
    )
}

@Composable
fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { DialogTitle(title) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true) },
        confirmButton = { TextButton({ onDone(text.ifBlank { initial }) }) { Text(tr("OK", "تأیید"), color = StudioColors.Accent) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
    )
}
