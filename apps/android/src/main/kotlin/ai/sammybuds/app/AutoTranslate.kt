package ai.sammybuds.app

import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.google.mlkit.nl.languageid.LanguageIdentification
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume

/** One heard sentence: what was said, in which language, and the translation. */
data class Heard(val text: String, val from: Lang, val out: String, val to: Lang, val mine: Boolean, val detectedBy: String)

/**
 * Hands-free two-way translator. Nobody picks languages:
 *  - Speech recognition runs with language detection (Android 14+) across the supported languages, and
 *    ML Kit language ID double-checks the text.
 *  - Your language is learned from the phone; the other person's language is whatever non-you language is heard.
 *  - What THEY say is translated into your language and played in your buds.
 *  - What YOU say is translated into theirs and played from the phone's loudspeaker, so they hear it.
 */
class AutoTranslator(private val ctx: Context) {
    private val tr = Translators()
    private val langId = LanguageIdentification.getClient()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var player: MediaPlayer? = null
    private var rec: SpeechRecognizer? = null

    var me: Lang = LANGS.firstOrNull { it.tag == java.util.Locale.getDefault().language } ?: LANGS.first()
    var them: Lang? = null
    var wifiOnly = true
    private var expectMe = true            // turn-taking prior when detection is unavailable

    init { tts = TextToSpeech(ctx.applicationContext) { ttsReady = it == TextToSpeech.SUCCESS } }

    private fun byTag(t: String?) = t?.let { tag -> LANGS.firstOrNull { tag.lowercase().startsWith(it.tag) } }

    /** Listens once. Returns (text, detected language tag or null). Must run on Main. */
    private suspend fun listen(hint: Lang): Pair<String, String?>? = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { k ->
            val r = SpeechRecognizer.createSpeechRecognizer(ctx).also { rec = it }
            var detected: String? = null
            val done = { v: Pair<String, String?>? -> if (k.isActive) k.resume(v); r.destroy(); rec = null }
            r.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(p: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(v: Float) { level = v }
                override fun onBufferReceived(b: ByteArray?) {}
                override fun onEndOfSpeech() {}
                override fun onPartialResults(p: Bundle?) {
                    partial = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull() ?: partial
                }
                override fun onEvent(t: Int, p: Bundle?) {}
                override fun onLanguageDetection(results: Bundle) {
                    if (Build.VERSION.SDK_INT >= 34) detected = results.getString(SpeechRecognizer.DETECTED_LANGUAGE) ?: detected
                }
                override fun onError(e: Int) { done(null) }
                override fun onResults(p: Bundle?) {
                    val t = p?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                    if (Build.VERSION.SDK_INT >= 34) detected = p?.getString(SpeechRecognizer.DETECTED_LANGUAGE) ?: detected
                    done(t?.takeIf { it.isNotBlank() }?.let { it to detected })
                }
            })
            val all = ArrayList(LANGS.map { it.speechTag })
            val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, hint.speechTag)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            if (Build.VERSION.SDK_INT >= 34) {
                val pair = ArrayList(listOfNotNull(me.speechTag, them?.speechTag).ifEmpty { all })
                i.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, if (them == null) all else pair)
                    .putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH, RecognizerIntent.LANGUAGE_SWITCH_BALANCED)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, if (them == null) all else pair)
            }
            partial = ""
            r.startListening(i)
            k.invokeOnCancellation { r.cancel(); r.destroy() }
        }
    }

    @Volatile var level = 0f
    @Volatile var partial = ""

    private suspend fun identify(text: String): String? = suspendCancellableCoroutine { k ->
        langId.identifyLanguage(text).addOnSuccessListener { k.resume(it.takeIf { t -> t != "und" }) }.addOnFailureListener { k.resume(null) }
    }

    /** One full turn: listen, work out who spoke, translate, speak to the right person. */
    suspend fun turn(onStatus: (String) -> Unit): Heard? {
        val hint = if (expectMe || them == null) me else them!!
        onStatus("Listening…")
        val (text, recDetected) = listen(hint) ?: return null
        var by = "speech detector"
        val src = byTag(recDetected) ?: byTag(identify(text)).also { by = "text check" } ?: hint.also { by = "turn order" }
        val mine = src.tag == me.tag
        if (!mine) them = src
        val target = if (mine) them ?: LANGS.first { it.tag == if (me.tag == "hi") "te" else "hi" } else me
        onStatus("Translating ${src.name} → ${target.name}…")
        tr.prepare(src, target, wifiOnly)
        val out = tr.translate(text, src, target)
        expectMe = !mine
        onStatus("Speaking ${target.name}${if (mine) " on the loudspeaker" else " in your buds"}…")
        speak(out, target, loud = mine)
        return Heard(text, src, out, target, mine, by)
    }

    /** Speaks [text]; loud=true forces the phone loudspeaker so the other person hears it. Suspends until done. */
    private suspend fun speak(text: String, lang: Lang, loud: Boolean) {
        val t = tts ?: return
        if (!ttsReady) return
        t.language = lang.locale
        val f = File(ctx.cacheDir, "tr.wav")
        val ok = suspendCancellableCoroutine { k ->
            t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) {}
                override fun onDone(id: String?) { if (k.isActive) k.resume(true) }
                @Deprecated("") override fun onError(id: String?) { if (k.isActive) k.resume(false) }
            })
            t.synthesizeToFile(text, null, f, "tr")
        }
        if (!ok) return
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { k ->
                val mp = MediaPlayer().also { player = it }
                mp.setDataSource(f.absolutePath)
                if (loud) ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { mp.setPreferredDevice(it) }
                mp.setOnCompletionListener { it.release(); player = null; if (k.isActive) k.resume(Unit) }
                mp.setOnErrorListener { m, _, _ -> m.release(); player = null; if (k.isActive) k.resume(Unit); true }
                mp.prepare(); mp.start()
                k.invokeOnCancellation { runCatching { mp.stop(); mp.release() } }
            }
        }
    }

    fun stop() { rec?.cancel(); player?.runCatching { stop(); release() }; player = null; tts?.stop() }
    fun close() { stop(); tts?.shutdown(); tr.close(); langId.close() }
}
