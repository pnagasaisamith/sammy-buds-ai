package ai.sammybuds.app

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Languages offered, filtered to the ones Google ML Kit's free on-device translator supports. */
data class Lang(val tag: String, val name: String, val speechTag: String) {
    val mlkit: String? get() = TranslateLanguage.fromLanguageTag(tag)
    val locale: Locale get() = Locale.forLanguageTag(speechTag)
}

val LANGS = listOf(
    Lang("en", "English", "en-IN"), Lang("hi", "Hindi", "hi-IN"), Lang("te", "Telugu", "te-IN"), Lang("ta", "Tamil", "ta-IN"),
    Lang("kn", "Kannada", "kn-IN"), Lang("ml", "Malayalam", "ml-IN"), Lang("mr", "Marathi", "mr-IN"), Lang("bn", "Bengali", "bn-IN"),
    Lang("gu", "Gujarati", "gu-IN"), Lang("ur", "Urdu", "ur-IN"), Lang("ar", "Arabic", "ar"), Lang("es", "Spanish", "es-ES"),
    Lang("fr", "French", "fr-FR"), Lang("de", "German", "de-DE"), Lang("ja", "Japanese", "ja-JP"), Lang("zh", "Chinese", "zh-CN"),
).filter { it.mlkit != null }

/**
 * Free translation: Google ML Kit downloads a ~30 MB model per language once (over Wi-Fi or mobile data),
 * then translates fully on the phone, offline, with no key and no per-use cost.
 */
class Translators {
    private val cache = HashMap<String, Translator>()

    private fun get(from: Lang, to: Lang): Translator = cache.getOrPut("${from.tag}>${to.tag}") {
        Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(from.mlkit!!).setTargetLanguage(to.mlkit!!).build())
    }

    suspend fun prepare(from: Lang, to: Lang, wifiOnly: Boolean) = suspendCancellableCoroutine { k ->
        val cond = DownloadConditions.Builder().apply { if (wifiOnly) requireWifi() }.build()
        get(from, to).downloadModelIfNeeded(cond).addOnSuccessListener { k.resume(Unit) }.addOnFailureListener { k.resumeWithException(it) }
    }

    suspend fun translate(text: String, from: Lang, to: Lang): String = suspendCancellableCoroutine { k ->
        get(from, to).translate(text).addOnSuccessListener { k.resume(it) }.addOnFailureListener { k.resumeWithException(it) }
    }

    fun close() = cache.values.forEach { it.close() }
}
