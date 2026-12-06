package com.chris.screentranslate

import android.content.Context
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

/** Which OCR model(s) to use for reading the screen. */
enum class ScriptMode(val label: String) {
    AUTO("Auto-detect"),
    CHINESE("Chinese"),
    JAPANESE("Japanese"),
    KOREAN("Korean"),
    LATIN("Latin alphabet (French, German, Spanish…)")
}

object Prefs {
    private const val FILE = "settings"
    private const val KEY_TARGET = "target_language"
    private const val KEY_SCRIPT = "script_mode"

    fun targetLanguage(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString(KEY_TARGET, TranslateLanguage.ENGLISH) ?: TranslateLanguage.ENGLISH

    fun setTargetLanguage(ctx: Context, code: String) =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_TARGET, code).apply()

    fun scriptMode(ctx: Context): ScriptMode {
        val name = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_SCRIPT, null)
        return ScriptMode.entries.firstOrNull { it.name == name } ?: ScriptMode.AUTO
    }

    fun setScriptMode(ctx: Context, mode: ScriptMode) =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_SCRIPT, mode.name).apply()
}

object Langs {
    /** "zh" -> "Chinese", "en" -> "English" */
    fun displayName(code: String): String =
        Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
            .replaceFirstChar { it.uppercase() }
            .ifBlank { code }
}
