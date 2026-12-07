package ir.sina.tgsstudio.data

import android.content.Context
import ir.sina.tgsstudio.ui.Lang
import java.util.Locale

/** Small persisted UI state: language and which editor panels were open. */
class AppPrefs(context: Context) {
    private val sp = context.getSharedPreferences("studio", Context.MODE_PRIVATE)

    /** "system", "fa" or "en". */
    var languageSetting: String
        get() = sp.getString("lang", "system") ?: "system"
        set(v) { sp.edit().putString("lang", v).apply() }

    fun language(): Lang = when (languageSetting) {
        "fa" -> Lang.FA
        "en" -> Lang.EN
        else -> if (Locale.getDefault().language == "fa") Lang.FA else Lang.EN
    }

    /** dark, light, neon or custom. */
    var themeSetting: String
        get() = sp.getString("theme", "dark") ?: "dark"
        set(v) { sp.edit().putString("theme", v).apply() }

    /** Six-digit RGB accent used by the custom theme. */
    var themeAccent: String
        get() = sp.getString("themeAccent", "1E7BFF") ?: "1E7BFF"
        set(v) { sp.edit().putString("themeAccent", v.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.take(6)).apply() }

    var uiFontScale: Float
        get() = sp.getFloat("uiFontScale", 1.0f).coerceIn(0.8f, 1.4f)
        set(v) { sp.edit().putFloat("uiFontScale", v.coerceIn(0.8f, 1.4f)).apply() }

    var uiFontFamily: String
        get() = sp.getString("uiFontFamily", "sans") ?: "sans"
        set(v) { sp.edit().putString("uiFontFamily", v).apply() }

    var importedFontPath: String?
        get() = sp.getString("fontPath", null)
        set(v) { sp.edit().putString("fontPath", v).apply() }

    var openPanel: String
        get() = sp.getString("panel", "layers") ?: "layers"
        set(v) { sp.edit().putString("panel", v).apply() }
    var panelOpen: Boolean
        get() = sp.getBoolean("panelOpen", false)
        set(v) { sp.edit().putBoolean("panelOpen", v).apply() }
    var panelHeightDp: Float
        get() = sp.getFloat("panelHeight", 260f)
        set(v) { sp.edit().putFloat("panelHeight", v).apply() }
    var workspace: String
        get() = sp.getString("workspace", "design") ?: "design"
        set(v) { sp.edit().putString("workspace", v).apply() }

    var showGrid: Boolean
        get() = sp.getBoolean("canvasGrid", false)
        set(v) { sp.edit().putBoolean("canvasGrid", v).apply() }
    var showRulers: Boolean
        get() = sp.getBoolean("canvasRulers", false)
        set(v) { sp.edit().putBoolean("canvasRulers", v).apply() }
    var snapToGrid: Boolean
        get() = sp.getBoolean("canvasSnap", false)
        set(v) { sp.edit().putBoolean("canvasSnap", v).apply() }
    var gridSpacing: Float
        get() = sp.getFloat("canvasGridSpacing", 50f)
        set(v) { sp.edit().putFloat("canvasGridSpacing", v.coerceIn(5f, 500f)).apply() }
}
