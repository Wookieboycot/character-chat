package io.github.wookieboycot.characterchat

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Reads texts aloud with the phone's own voices. Only voices that work without internet are used. */
class Voice(private val app: App) {
    private var tts: TextToSpeech? = null
    private var ready = false
    private val waiting = ArrayList<(Boolean) -> Unit>()

    private fun start(done: (Boolean) -> Unit) {
        if (ready) return done(true)
        waiting += done
        if (tts != null) return
        tts = TextToSpeech(app) { s -> app.main.post {
            ready = s == TextToSpeech.SUCCESS
            if (!ready) { tts?.shutdown(); tts = null }
            waiting.toList().also { waiting.clear() }.forEach { it(ready) }
        } }
    }

    private fun all() = runCatching { tts?.voices.orEmpty() }.getOrDefault(emptySet())
        .filter { !it.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features && it.locale.language == Locale.getDefault().language }.sortedBy { it.locale.toLanguageTag() + it.name }

    /** The voices to choose from: what they are called inside the phone, and what to show. */
    fun choices(done: (List<Pair<String, String>>) -> Unit) = start { done(all().mapIndexed { i, v -> v.name to "Voice ${i + 1} (${v.locale.displayCountry.ifEmpty { v.locale.displayLanguage }})" }) }

    /** Reads [text] as [p]. [failed] is called when there is no voice for it. */
    fun say(p: Person, text: String, next: Boolean = false, failed: () -> Unit = {}) = start { ok ->
        val v = all().let { a -> a.firstOrNull { it.name == p.voice } ?: a.firstOrNull { it.locale.country == Locale.getDefault().country } ?: a.firstOrNull() }
        val t = tts
        if (!ok || v == null || t == null) return@start failed()
        t.voice = v; t.setPitch(0.6f + p.pitch * 0.08f); t.setSpeechRate(0.6f + p.speed * 0.08f)
        t.speak(spoken(text), if (next) TextToSpeech.QUEUE_ADD else TextToSpeech.QUEUE_FLUSH, null, "text")
    }
    fun stop() { if (ready) tts?.stop() }

    companion object {
        /** Leaves out what sounds silly when it is read, like emoji and links. */
        fun spoken(t: String) = t.replace(Regex("https?://\\S+"), "link").replace(Regex("[\\p{So}\\p{Sk}\\p{Cs}\\uFE0F\\u200D*_~]"), "").replace(Regex("\\s+"), " ").trim()
    }
}

/** Turns speech into text on the phone itself. Phones that can't do that don't get the button. */
class Listener(private val a: Activity, private val onText: (String) -> Unit, private val onEnd: (String?) -> Unit) {
    private var r: SpeechRecognizer? = null
    val on get() = r != null

    fun start() {
        val s = SpeechRecognizer.createOnDeviceSpeechRecognizer(a); r = s
        s.setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotEmpty() }?.let(onText) }
            override fun onResults(b: Bundle?) { best(b).takeIf { it.isNotEmpty() }?.let(onText); end(null) }
            override fun onError(e: Int) = end(when (e) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT, SpeechRecognizer.ERROR_CLIENT -> null
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Your phone needs offline speech for your language first. Look for Offline speech recognition in the phone's settings. Your keyboard's own microphone works too."
                else -> "Listening didn't work. Your keyboard's own microphone works too."
            })
            override fun onReadyForSpeech(b: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(v: Float) {}
            override fun onBufferReceived(b: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(t: Int, b: Bundle?) {}
        })
        s.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag()).putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
    }
    fun finish() { r?.stopListening() }
    fun end(problem: String?) { val s = r ?: return; r = null; s.destroy(); onEnd(problem) }

    companion object { fun possible(a: Activity) = SpeechRecognizer.isOnDeviceRecognitionAvailable(a) }
}
