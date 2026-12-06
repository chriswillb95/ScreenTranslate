package com.chris.screentranslate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentifier
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.tasks.await

/** One block of text found on screen, with its translation (null = left as is). */
data class TranslatedBlock(
    val box: Rect,
    val lineCount: Int,
    val original: String,
    val translated: String?
)

data class TranslationResult(
    val sourceLang: String,
    val targetLang: String,
    val blocks: List<TranslatedBlock>
) {
    val translatedCount: Int get() = blocks.count { it.translated != null }
}

/** A friendly, expected outcome (no text, already in English…) rather than a crash. */
class NothingToTranslateException(message: String) : Exception(message)

/** Screenshot -> OCR -> language detection -> on-device translation. */
class ScreenTranslator(private val context: Context) {

    private enum class Script(val defaultLang: String?) {
        CHINESE(TranslateLanguage.CHINESE),
        JAPANESE(TranslateLanguage.JAPANESE),
        KOREAN(TranslateLanguage.KOREAN),
        LATIN(null)
    }

    suspend fun translate(bitmap: Bitmap, progress: (String) -> Unit): TranslationResult = coroutineScope {
        progress("Reading text…")
        val (text, script) = recognize(bitmap, Prefs.scriptMode(context))
        val rawBlocks = text.textBlocks.filter { it.boundingBox != null && it.text.isNotBlank() }
        if (rawBlocks.isEmpty()) throw NothingToTranslateException("No text found on this screen")

        val target = Prefs.targetLanguage(context)
        val langId = LanguageIdentification.getClient()
        try {
            val allText = rawBlocks.joinToString("\n") { it.text }.take(3000)
            val source = toTranslateLang(langId.identifyLanguage(allText).await())
                ?: script.defaultLang
                ?: throw NothingToTranslateException("Couldn't tell what language this screen is in")
            if (source == target) {
                throw NothingToTranslateException("This screen is already in ${Langs.displayName(target)}")
            }

            val translator = Translation.getClient(
                TranslatorOptions.Builder()
                    .setSourceLanguage(source)
                    .setTargetLanguage(target)
                    .build()
            )
            try {
                ensureModels(translator, source, target, progress)
                progress("Translating from ${Langs.displayName(source)}…")
                val sourceIsLatin = script == Script.LATIN
                val blocks = rawBlocks.map { block ->
                    async {
                        val original = block.text
                        val translated = if (needsTranslation(original, target, sourceIsLatin, langId)) {
                            translator.translate(joinLines(original, source)).await()
                                .trim()
                                .takeIf { it.isNotEmpty() && it != original }
                        } else null
                        TranslatedBlock(
                            box = Rect(block.boundingBox!!),
                            lineCount = block.lines.size.coerceAtLeast(1),
                            original = original,
                            translated = translated
                        )
                    }
                }.awaitAll().sortedWith(compareBy({ it.box.top }, { it.box.left }))

                if (blocks.none { it.translated != null }) {
                    throw NothingToTranslateException("Nothing on this screen needed translating")
                }
                TranslationResult(source, target, blocks)
            } finally {
                translator.close()
            }
        } finally {
            langId.close()
        }
    }

    // ---- OCR ----------------------------------------------------------------------------

    private fun recognizerFor(script: Script): TextRecognizer = when (script) {
        Script.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        Script.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        Script.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
        Script.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    private suspend fun ocr(script: Script, image: InputImage): Text {
        val recognizer = recognizerFor(script)
        try {
            return recognizer.process(image).await()
        } finally {
            recognizer.close()
        }
    }

    private suspend fun recognize(bitmap: Bitmap, mode: ScriptMode): Pair<Text, Script> = coroutineScope {
        val image = InputImage.fromBitmap(bitmap, 0)
        when (mode) {
            ScriptMode.CHINESE -> ocr(Script.CHINESE, image) to Script.CHINESE
            ScriptMode.JAPANESE -> ocr(Script.JAPANESE, image) to Script.JAPANESE
            ScriptMode.KOREAN -> ocr(Script.KOREAN, image) to Script.KOREAN
            ScriptMode.LATIN -> ocr(Script.LATIN, image) to Script.LATIN
            ScriptMode.AUTO -> {
                // Run the three Asian-script readers side by side and keep the one that
                // found the most characters of its own script. (They all read Latin too.)
                val zh = async { ocr(Script.CHINESE, image) }
                val ja = async { ocr(Script.JAPANESE, image) }
                val ko = async { ocr(Script.KOREAN, image) }
                val zhText = zh.await()
                val jaText = ja.await()
                val koText = ko.await()

                val zhScore = zhText.text.count { isHan(it) }
                val koScore = koText.text.count { isHangul(it) }
                val kana = jaText.text.count { isKana(it) }
                val jaCjk = jaText.text.count { isKana(it) || isHan(it) }
                // Japanese is only picked when a real share of it is kana, so Chinese
                // text with a stray misread kana doesn't get treated as Japanese.
                val jaScore = if (kana >= 3 && kana >= jaCjk * 0.15) jaCjk else 0

                val best = maxOf(zhScore, koScore, jaScore)
                when {
                    best < 2 -> ocr(Script.LATIN, image) to Script.LATIN
                    best == jaScore -> jaText to Script.JAPANESE
                    best == koScore -> koText to Script.KOREAN
                    else -> zhText to Script.CHINESE
                }
            }
        }
    }

    // ---- Translation helpers ---------------------------------------------------------

    private suspend fun ensureModels(
        translator: Translator,
        source: String,
        target: String,
        progress: (String) -> Unit
    ) {
        val manager = RemoteModelManager.getInstance()
        val missing = listOf(source, target).distinct().filterNot {
            manager.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).await()
        }
        if (missing.isNotEmpty()) {
            progress("Downloading ${missing.joinToString(" + ") { Langs.displayName(it) }} language pack (one-time, about 30 MB)…")
        }
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw NothingToTranslateException(
                "Couldn't download the ${Langs.displayName(source)} language pack. Check your internet connection and try again."
            )
        }
    }

    /** Decide whether a block is worth translating (skips numbers, brand names, text already in the target language). */
    private suspend fun needsTranslation(
        text: String,
        target: String,
        sourceIsLatinScript: Boolean,
        langId: LanguageIdentifier
    ): Boolean {
        if (text.none { it.isLetter() }) return false
        val detected = toTranslateLang(langId.identifyLanguage(text).await())
        if (detected == target) return false
        val hasNonLatin = text.any {
            it.isLetter() && Character.UnicodeScript.of(it.code) != Character.UnicodeScript.LATIN
        }
        return when {
            hasNonLatin -> true
            sourceIsLatinScript -> true
            else -> detected != null   // a Latin word on an Asian-language page: only if clearly foreign
        }
    }

    private fun joinLines(text: String, source: String): String =
        if (source == TranslateLanguage.CHINESE || source == TranslateLanguage.JAPANESE) {
            text.replace("\n", "")
        } else {
            text.replace("\n", " ")
        }

    private fun toTranslateLang(tag: String): String? {
        if (tag == "und" || tag.contains("-Latn")) return null
        return TranslateLanguage.fromLanguageTag(tag)
    }

    private fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN
    private fun isHangul(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HANGUL
    private fun isKana(c: Char): Boolean {
        val s = Character.UnicodeScript.of(c.code)
        return s == Character.UnicodeScript.HIRAGANA || s == Character.UnicodeScript.KATAKANA
    }
}
