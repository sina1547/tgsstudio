package ir.sina.tgsstudio.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import java.io.File
import ir.sina.tgsstudio.editor.Creator
import ir.sina.tgsstudio.editor.Skeleton
import ir.sina.tgsstudio.editor.Target
import ir.sina.tgsstudio.editor.ShapeTarget
import ir.sina.tgsstudio.editor.LayerTarget
import ir.sina.tgsstudio.document.json.JsonArr
import ir.sina.tgsstudio.document.json.JsonNum
import ir.sina.tgsstudio.document.json.JsonObj
import ir.sina.tgsstudio.document.json.JsonStr
import ir.sina.tgsstudio.renderer.Rgba

@Composable
private fun AddTile(ic: Ic, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.height(78.dp).clip(RoundedCornerShape(14.dp)).background(StudioColors.PanelRaised).clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(ic, StudioColors.TextPrimary, 26.dp)
        Text(label, color = StudioColors.TextMuted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun AddPanel(state: EditorState, onPickSvg: () -> Unit, onText: () -> Unit) {
    val w = state.session.doc.width / 2.0; val h = state.session.doc.height / 2.0
    val selectLayersHint = tr("Select one or more layers first.", "ابتدا یک یا چند لایه را انتخاب کنید.")
    fun add(block: ir.sina.tgsstudio.editor.EditorSession.() -> Unit) { state.act(block); state.tool = Tool.SELECT;  }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Ic.Add, StudioColors.Accent, 20.dp)
            Text(tr("Add", "افزودن"), color = StudioColors.TextPrimary, fontSize = 16.sp, modifier = Modifier.padding(horizontal = 8.dp))
        }
        Text(tr("Tap to place at the center, or pick a tool in the toolbar and drag on the canvas.", "برای قرار دادن در مرکز بزنید، یا از نوار ابزار یک ابزار انتخاب کنید و روی بوم بکشید."), color = StudioColors.TextMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AddTile(Ic.Rect, tr("Rectangle", "مستطیل"), { add { addRect(w, h, 220.0, 160.0) } }, Modifier.weight(1f))
            AddTile(Ic.Ellipse, tr("Ellipse", "بیضی"), { add { addEllipse(w, h, 200.0, 200.0) } }, Modifier.weight(1f))
            AddTile(Ic.Star, tr("Star", "ستاره"), { add { addStar(w, h, 110.0, points = state.starPoints) } }, Modifier.weight(1f))
            AddTile(Ic.Polygon, tr("Polygon", "چندضلعی"), { add { addPolygon(w, h, 110.0, points = state.polygonSides) } }, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AddTile(Ic.Pen, tr("Pen path", "مسیر آزاد"), { state.tool = Tool.PEN; state.updatePanel(null); state.changed() }, Modifier.weight(1f))
            AddTile(Ic.Text, tr("Text", "متن"), onText, Modifier.weight(1f))
            AddTile(Ic.Svg, "SVG", onPickSvg, Modifier.weight(1f))
            AddTile(Ic.NullLayer, tr("Null", "لایهٔ خالی"), {
                state.act { edit("Add null") { val l = Creator.nullLayer(doc, doc.root.arr("layers"), "Null"); Creator.insertLayer(doc, null, l) } }
            }, Modifier.weight(1f))
        }
        Text(tr("Objects & groups", "آبجکت‌ها و گروه‌ها"), color = StudioColors.TextMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AddTile(Ic.Link, tr("Linked Null", "Null متصل"), {
                val children = state.session.selection.map { it.layer }.distinct()
                if (children.isNotEmpty()) state.act { createNullParent(children) }
                else state.message = selectLayersHint
            }, Modifier.weight(1f))
            AddTile(Ic.Group, tr("Empty Group", "گروه خالی"), {
                state.act { addEmptyGroup(w, h) }; 
            }, Modifier.weight(1f))
            AddTile(Ic.NullLayer, tr("Null", "لایهٔ Null"), {
                state.act { edit("Add null") { val l = Creator.nullLayer(doc, doc.root.arr("layers"), "Null"); Creator.insertLayer(doc, null, l) } }
            }, Modifier.weight(1f))
        }
    }
}

/** Text is shaped with the selected imported font, then converted to editable TGS vector paths. */
@Composable
fun TextDialog(
    state: EditorState, onImportFont: () -> Unit, onDismiss: () -> Unit,
    parent: Target? = null, editingTarget: ShapeTarget? = null,
) {
    val existing = editingTarget?.let { state.session.index.shapeRaw(it.ref) }
    var text by remember(editingTarget) { mutableStateOf(existing?.string("sinaText").orEmpty()) }
    var fontWeightText by remember(editingTarget) {
        mutableStateOf((existing?.int("sinaTextWeight") ?: if (existing?.int("sinaTextBold") == 1) 700 else 400).toString())
    }
    val fontWeight = fontWeightText.toIntOrNull()?.coerceIn(100, 900) ?: 400
    val bold = fontWeight >= 600
    var trackingText by remember(editingTarget) { mutableStateOf((existing?.double("sinaTextTracking") ?: 0.0).toString()) }
    var alignment by remember(editingTarget) { mutableStateOf((existing?.int("sinaTextAlignment") ?: 2).coerceIn(0, 2)) }
    var italic by remember(editingTarget) { mutableStateOf(existing?.int("sinaTextItalic") == 1) }
    var filledOutline by remember(editingTarget) { mutableStateOf(editingTarget == null || existing?.int("sinaTextMode") != 0) }
    var lineSpacing by remember(editingTarget) { mutableStateOf((existing?.double("sinaTextLeading") ?: 1.0).toString()) }
    var fontSize by remember(editingTarget) { mutableStateOf((existing?.double("sinaTextSize") ?: 220.0).toString()) }
    var color by remember(editingTarget) { mutableStateOf(Rgba(existing?.double("sinaTextColorR") ?: 1.0, existing?.double("sinaTextColorG") ?: 1.0, existing?.double("sinaTextColorB") ?: 1.0, existing?.double("sinaTextColorA") ?: 1.0)) }
    var picking by remember { mutableStateOf(false) }
    var useSavedFont by remember(editingTarget) { mutableStateOf(editingTarget != null) }
    val savedFontPath = existing?.string("sinaTextFont")?.takeIf { it.isNotBlank() }
    val activeFontPath = if (useSavedFont) savedFontPath ?: state.fontPath else state.fontPath
    val context = LocalContext.current
    var showFontLibrary by remember { mutableStateOf(false) }
    var fontLibraryRevision by remember { mutableStateOf(0) }
    val savedFonts = remember(showFontLibrary, fontLibraryRevision) {
        File(context.filesDir, "fonts").listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("ttf", "otf") }
            ?.sortedBy { it.name.lowercase() }
            .orEmpty()
    }
    var error by remember { mutableStateOf<String?>(null) }
    val noText = tr("Couldn't turn this text into vectors.", "نتوانستم متن را به مسیر برداری تبدیل کنم.")
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = StudioColors.Panel,
        title = { Text(if (editingTarget == null) tr("Add text", "افزودن متن") else tr("Edit text", "ویرایش متن"), color = StudioColors.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(text, { text = it; error = null }, minLines = 2, maxLines = 4, label = { Text(tr("Text", "متن")) }, modifier = Modifier.fillMaxWidth())
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(tr("Import TTF / OTF", "واردکردن فونت"), { useSavedFont = false; onImportFont() })
                    SmallButton(tr("Font library", "کتابخانه فونت"), { showFontLibrary = true })
                    Text(activeFontPath?.substringAfterLast('/') ?: tr("System font", "فونت سیستم"), color = StudioColors.TextMuted, fontSize = 11.sp, maxLines = 1, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(fontSize, { fontSize = it.filter { ch -> ch.isDigit() || ch == '.' } }, singleLine = true, label = { Text(tr("Size (px)", "اندازه (پیکسل)")) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(lineSpacing, { lineSpacing = it.filter { ch -> ch.isDigit() || ch == '.' } }, singleLine = true, label = { Text(tr("Line height ×", "ارتفاع خط ×")) }, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(fontWeightText, { fontWeightText = it.filter(Char::isDigit) }, singleLine = true, label = { Text(tr("Weight (100–900)", "وزن (۱۰۰ تا ۹۰۰)")) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(trackingText, { trackingText = it.filter { ch -> ch.isDigit() || ch == '.' || ch == '-' } }, singleLine = true, label = { Text(tr("Tracking (px)", "فاصله حروف")) }, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Swatch(color.toColor(), { picking = true })
                    SmallButton(tr("Bold", "ضخیم"), { fontWeightText = if (bold) "400" else "700" }, primary = bold)
                    SmallButton(tr("Italic", "مورب"), { italic = !italic }, primary = italic)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(tr("Left", "چپ"), { alignment = 0 }, primary = alignment == 0)
                    SmallButton(tr("Center", "وسط"), { alignment = 2 }, primary = alignment == 2)
                    SmallButton(tr("Right", "راست"), { alignment = 1 }, primary = alignment == 1)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SmallButton(tr("Filled outline", "حروف توپر"), { filledOutline = true }, primary = filledOutline)
                    SmallButton(tr("Centerline", "خط مرکزی"), { filledOutline = false }, primary = !filledOutline)
                }
                Text(
                    tr("Text source and typography settings are saved with the editable vector group. Convert it to shapes when you no longer need text editing.", "متن اصلی و تنظیمات تایپوگرافی همراه گروه برداری ذخیره می‌شوند؛ هر زمان ویرایش متن لازم نبود آن را به شکل تبدیل کنید."),
                    color = StudioColors.TextMuted, fontSize = 12.sp,
                )
                error?.let { Text(it, color = StudioColors.Danger, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton({
                val px = fontSize.toFloatOrNull()?.coerceIn(12f, 600f) ?: 220f
                val leading = lineSpacing.toFloatOrNull()?.coerceIn(0.8f, 2.5f) ?: 1f
                val weight = fontWeightText.toIntOrNull()?.coerceIn(100, 900) ?: 400
                val trackingPx = trackingText.toFloatOrNull()?.coerceIn(-100f, 200f) ?: 0f
                val vector = if (filledOutline) TextRaster.vectorOutlines(
                    text, px, weight >= 600, activeFontPath, leading, italic,
                    alignment = alignment, tracking = trackingPx, fontWeight = weight,
                ) else null
                val mask = if (!filledOutline) TextRaster.mask(
                    text, px, weight >= 600, activeFontPath, leading, italic,
                    alignment = alignment, tracking = trackingPx, fontWeight = weight,
                ) else null
                val layoutWidth = vector?.width ?: mask?.width ?: 0
                val layoutHeight = vector?.height ?: mask?.height ?: 0
                if (layoutWidth <= 0 || layoutHeight <= 0) {
                    error = noText
                } else {
                    val scale = minOf(380.0 / layoutWidth, 200.0 / layoutHeight).coerceAtMost(1.0)
                    val layerName = text.lineSequence().first().take(24).ifBlank { "Text" }
                    val added = if (filledOutline) {
                        val contours = vector?.contours.orEmpty()
                        if (contours.isEmpty()) false else if (editingTarget != null) {
                            state.act { replaceOutlinedText(editingTarget, contours, scale, color, layerName, text, px.toDouble(), leading.toDouble(), activeFontPath, weight >= 600, italic, weight, trackingPx.toDouble(), alignment) }
                        } else {
                            state.act { addOutlinedText(contours, scale, color, layerName, parent, text, px.toDouble(), leading.toDouble(), activeFontPath, weight >= 600, italic, weight, trackingPx.toDouble(), alignment) } != null
                        }
                    } else {
                        val lines = Skeleton.centerline(mask ?: error(noText))
                        if (lines.paths.isEmpty()) false else if (editingTarget != null) {
                            state.act { replaceCenterlineText(editingTarget, lines, scale, color, layerName, text, px.toDouble(), leading.toDouble(), activeFontPath, weight >= 600, italic, weight, trackingPx.toDouble(), alignment) }
                        } else {
                            state.act { addCenterlineText(lines, scale, color, layerName, parent, text, px.toDouble(), leading.toDouble(), activeFontPath, weight >= 600, italic, weight, trackingPx.toDouble(), alignment) } != null
                        }
                    }
                    if (!added) error = noText
                    else onDismiss()
                }
            }) { Text(if (editingTarget == null) tr("Add", "افزودن") else tr("Save text", "ذخیره متن"), color = StudioColors.Accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
    )
    if (showFontLibrary) {
        AlertDialog(
            onDismissRequest = { showFontLibrary = false },
            containerColor = StudioColors.Panel,
            title = { Text(tr("Saved fonts", "فونت‌های ذخیره‌شده"), color = StudioColors.TextPrimary) },
            text = {
                if (savedFonts.isEmpty()) {
                    Text(tr("No imported fonts yet. Import a TTF or OTF file to keep it here.", "هنوز فونتی وارد نشده است. یک فایل TTF یا OTF وارد کنید تا اینجا ذخیره شود."), color = StudioColors.TextMuted)
                } else {
                    Column(
                        Modifier.fillMaxWidth().heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        savedFonts.forEach { fontFile ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        state.persistImportedFontPath(fontFile.absolutePath)
                                        useSavedFont = false
                                        showFontLibrary = false
                                    }.padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    fontFile.nameWithoutExtension,
                                    color = if (fontFile.absolutePath == activeFontPath) StudioColors.Accent else StudioColors.TextPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = {
                                    if (fontFile.delete()) {
                                        if (state.fontPath == fontFile.absolutePath) state.persistImportedFontPath(null)
                                        fontLibraryRevision++
                                    }
                                }) {
                                    Text(tr("Delete", "حذف"), color = StudioColors.Danger, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFontLibrary = false }) {
                    Text(tr("Close", "بستن"), color = StudioColors.Accent)
                }
            },
        )
    }
    if (picking) ColorPickerDialog(color, { color = it }, { picking = false })
}


/**
 * Edits a native Lottie text layer in place. Unlike TextDialog (which creates
 * editable vector outlines), this keeps the original type=5 text layer and
 * updates its text-document payload so the text remains live after saving.
 */
@Composable
fun LiveTextDialog(state: EditorState, target: LayerTarget, onDismiss: () -> Unit) {
    val raw = state.session.index.layerRaw(target.layer)
    val style = raw?.obj("t")?.obj("d")?.arr("k")?.items
        ?.firstOrNull()?.let { (it as? JsonObj)?.obj("s") }
    val fontKey = style?.string("f").orEmpty()
    val fontInfo = state.session.doc.root.obj("fonts")?.arr("list")?.items
        ?.filterIsInstance<JsonObj>()?.firstOrNull { it.string("fName") == fontKey }
    var text by remember(target, state.tick) { mutableStateOf(style?.string("t").orEmpty()) }
    var family by remember(target, state.tick) {
        mutableStateOf(fontInfo?.string("fFamily") ?: fontKey.substringBeforeLast('-', "sans-serif"))
    }
    var sizeText by remember(target, state.tick) { mutableStateOf((style?.double("s") ?: 48.0).toString()) }
    val detectedWeight = fontInfo?.int("fWeight") ?: run {
        val styleName = fontInfo?.string("fStyle").orEmpty().lowercase().replace(" ", "").replace("-", "")
        when {
            "black" in styleName || "heavy" in styleName -> 900
            "extrabold" in styleName || "ultrabold" in styleName -> 800
            "bold" in styleName -> 700
            "semibold" in styleName || "demibold" in styleName -> 600
            "medium" in styleName -> 500
            "light" in styleName -> 300
            "extralight" in styleName || "ultralight" in styleName -> 200
            "thin" in styleName -> 100
            else -> 400
        }
    }
    var weightText by remember(target, state.tick) {
        mutableStateOf(detectedWeight.toString())
    }
    var italic by remember(target, state.tick) {
        mutableStateOf(fontInfo?.string("fStyle")?.contains("italic", true) == true)
    }
    var alignment by remember(target, state.tick) {
        mutableStateOf((style?.int("j") ?: 0).coerceIn(0, 2))
    }
    var lineHeightText by remember(target, state.tick) {
        mutableStateOf((style?.double("lh") ?: 57.6).toString())
    }
    var trackingText by remember(target, state.tick) {
        mutableStateOf((style?.double("tr") ?: style?.double("ls") ?: 0.0).toString())
    }
    val colors = style?.arr("fc")?.items.orEmpty().mapNotNull { (it as? JsonNum)?.value?.toDouble() }
    var color by remember(target, state.tick) {
        mutableStateOf(Rgba(
            colors.getOrElse(0) { 1.0 }, colors.getOrElse(1) { 1.0 },
            colors.getOrElse(2) { 1.0 }, style?.double("fa") ?: 1.0,
        ))
    }
    var picking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = StudioColors.Panel,
        title = { Text(tr("Edit live text", "ویرایش متن زنده"), color = StudioColors.TextPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(text, { text = it; error = null }, minLines = 2, maxLines = 5,
                    label = { Text(tr("Text content", "محتوای متن")) }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(family, { family = it }, singleLine = true,
                    label = { Text(tr("Font family", "خانواده فونت")) }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(sizeText, { sizeText = it.filter { c -> c.isDigit() || c == '.' } },
                        singleLine = true, label = { Text(tr("Size", "اندازه")) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(weightText, { weightText = it.filter(Char::isDigit) },
                        singleLine = true, label = { Text(tr("Weight", "وزن")) }, modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(lineHeightText, { lineHeightText = it.filter { c -> c.isDigit() || c == '.' } },
                        singleLine = true, label = { Text(tr("Line height", "ارتفاع خط")) }, modifier = Modifier.weight(1f))
                    OutlinedTextField(trackingText, { trackingText = it.filter { c -> c.isDigit() || c == '.' || c == '-' } },
                        singleLine = true, label = { Text(tr("Tracking", "فاصله حروف")) }, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Swatch(color.toColor(), { picking = true })
                    SmallButton(tr("Italic", "مورب"), { italic = !italic }, primary = italic)
                    SmallButton(tr("Left", "چپ"), { alignment = 0 }, primary = alignment == 0)
                    SmallButton(tr("Center", "وسط"), { alignment = 2 }, primary = alignment == 2)
                    SmallButton(tr("Right", "راست"), { alignment = 1 }, primary = alignment == 1)
                }
                Text(
                    tr("This edits the native text document directly. It does not rasterize or convert the layer to paths.",
                        "این بخش خودِ متن زنده را ویرایش می‌کند و لایه را به تصویر یا مسیر تبدیل نمی‌کند."),
                    color = StudioColors.TextMuted, fontSize = 12.sp,
                )
                error?.let { Text(it, color = StudioColors.Danger, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val fontSize = sizeText.toDoubleOrNull()?.takeIf { it in 1.0..1536.0 }
                val weight = weightText.toIntOrNull()?.coerceIn(100, 900)
                val lineHeight = lineHeightText.toDoubleOrNull()?.takeIf { it > 0.0 }
                val tracking = trackingText.toDoubleOrNull()
                if (fontSize == null || weight == null || lineHeight == null || tracking == null || family.isBlank()) {
                    error = if (state.isFa) "فونت و مقادیر عددی را بررسی کنید." else "Check the font and numeric values."
                } else {
                    val safeFamily = family.trim()
                    val styleName = when {
                        italic && weight >= 600 -> "Bold Italic"
                        italic -> "Italic"
                        weight >= 600 -> "Bold"
                        else -> "Regular"
                    }
                    val newFontKey = safeFamily.replace(Regex("\\s+"), "-") + "-" + styleName.replace(" ", "")
                    state.act {
                        edit("Edit live text layer") {
                            val layer = index.layerRaw(target.layer) ?: return@edit
                            if (layer.int("ty") != 5) return@edit
                            val textFrames = layer.obj("t")?.obj("d")?.arr("k")?.items.orEmpty()
                            val styles = textFrames.filterIsInstance<JsonObj>().mapNotNull { it.obj("s") }
                            if (styles.isEmpty()) return@edit
                            styles.forEach { item ->
                                item.putString("t", text)
                                item.putString("f", newFontKey)
                                item.putDouble("s", fontSize)
                                item.putInt("j", alignment)
                                item.putDouble("lh", lineHeight)
                                item.putDouble("tr", tracking)
                                item["fc"] = JsonArr(mutableListOf(JsonNum(color.r), JsonNum(color.g), JsonNum(color.b)))
                                item.putDouble("fa", color.a)
                            }
                            val fonts = doc.root.obj("fonts")?.arr("list")
                                ?: JsonArr().also { list ->
                                    val rootFonts = doc.root.obj("fonts") ?: JsonObj().also { doc.root["fonts"] = it }
                                    rootFonts["list"] = list
                                }
                            val entry = fonts.items.filterIsInstance<JsonObj>().firstOrNull { it.string("fName") == newFontKey }
                            val fontRecord = entry ?: JsonObj().also { fonts.items += it }
                            fontRecord.putString("fName", newFontKey)
                            fontRecord.putString("fFamily", safeFamily)
                            fontRecord.putString("fStyle", styleName)
                            fontRecord.putInt("fWeight", weight)
                            if (!fontRecord.has("ascent")) fontRecord.putDouble("ascent", 75.0)
                        }
                    }
                    onDismiss()
                }
            }) { Text(tr("Save live text", "ذخیره متن زنده"), color = StudioColors.Accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "انصراف"), color = StudioColors.TextMuted) } },
    )
    if (picking) ColorPickerDialog(color, { color = it }, { picking = false })
}
