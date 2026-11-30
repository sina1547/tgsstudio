package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
    hasSelectedLayer: Boolean,
    selectedLayerName: String?,
    onExportSelected: (ExportKind) -> Unit,
    onDismiss: () -> Unit,
) {
    var chooseSelected by remember { mutableStateOf(false) }
    val issues = remember { Validator.validate(doc) }
    val repairs = remember { Exporter.repairReport(doc) }
    val size = remember { Exporter.tgsSize(doc) }
    val errors = issues.count { it.severity == Severity.ERROR }

    if (chooseSelected) {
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
                        SmallButton("MP4", { onExport(ExportKind.MP4) }, ic = Ic.Export)
                        SmallButton("GIF", { onExport(ExportKind.GIF) })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SmallButton("WebM · α", { onExport(ExportKind.WEBM) })
                        SmallButton("WebP · α", { onExport(ExportKind.WEBP) })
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
