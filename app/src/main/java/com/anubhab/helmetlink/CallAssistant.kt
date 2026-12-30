package com.anubhab.helmetlink

import android.annotation.SuppressLint
import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.*
import android.provider.ContactsContract.PhoneLookup
import android.speech.*
import android.speech.tts.*
import android.telecom.*

class ScreeningInfo(val name: String?, val number: String?, val spam: Boolean, val time: Long)

class HelmetCallScreeningService : CallScreeningService() {
    companion object { @Volatile var last: ScreeningInfo? = null }
    override fun onScreenCall(d: Call.Details) {
        val label = d.callerDisplayName
        val words = listOf("spam", "telemarketer", "fraud")
        val failed = Build.VERSION.SDK_INT >= 30 &&
            d.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
        last = ScreeningInfo(label, d.handle?.schemeSpecificPart,
            failed || words.any { label?.contains(it, true) == true }, SystemClock.elapsedRealtime())
        respondToCall(d, CallResponse.Builder().build())   // never blocks by itself
    }
}

@SuppressLint("MissingPermission")
@Suppress("DEPRECATION")
class CallAssistant(private val s: RideService, private val tts: TextToSpeech) {
    var isRinging = false
        private set
    private val handler = Handler(Looper.getMainLooper())
    private val audio = s.getSystemService(AudioManager::class.java)
    private val telecom = s.getSystemService(TelecomManager::class.java)
    private val prefs = s.getSharedPreferences("ui", 0)
    private var listener: SpeechRecognizer? = null
    private var lock: PowerManager.WakeLock? = null
    private var ringBefore: Int? = null
    private var sco = false
    private var spamCall = false
    private fun on(key: String) = prefs.getBoolean(key, true)

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            @Deprecated("Required") override fun onError(id: String?) {}
            override fun onDone(id: String?) { if (id == "ask") handler.post { listen() } }
        })
    }

    fun ringing() {
        if (isRinging || !prefs.getBoolean("call_assist_enabled", false)) return
        isRinging = true
        if (on("call_button_enabled")) wake()
        handler.postDelayed({ announce() }, 900)   // wait for caller details
    }

    private fun announce() {
        val info = HelmetCallScreeningService.last
            ?.takeIf { SystemClock.elapsedRealtime() - it.time < 10000 }
        duck()
        spamCall = info?.spam == true && on("call_spam_decline_enabled")
        if (spamCall) {
            speak("Spam call detected. Auto declining in 7 seconds.", "spam")
            handler.postDelayed({ reject() }, 7000)
            return
        }
        val name = (contact(info?.number) ?: info?.name)
            ?.takeIf { n -> n.any { it.isLetter() } }   // never read digits
        val voice = on("call_voice_enabled")
        var words = if (name != null) "Incoming call from $name." else "Incoming call."
        if (voice) words += " Say Answer or Reject."
        speak(words, if (voice) "ask" else "info")
    }

    private fun contact(number: String?): String? = try {
        number?.let { n ->
            s.contentResolver.query(Uri.withAppendedPath(PhoneLookup.CONTENT_FILTER_URI, Uri.encode(n)),
                arrayOf(PhoneLookup.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }
    } catch (e: Exception) { null }

    private fun speak(words: String, id: String) {
        tts.speak(words, TextToSpeech.QUEUE_FLUSH, null, id)
    }

    private fun duck() = try {
        ringBefore = audio.getStreamVolume(AudioManager.STREAM_RING)
        audio.setStreamVolume(AudioManager.STREAM_RING, minOf(ringBefore!!, 1), 0)
    } catch (e: SecurityException) { }

    private fun listen() {
        if (!isRinging || !SpeechRecognizer.isRecognitionAvailable(s)) return
        try {
            audio.startBluetoothSco()
            sco = true
            handler.postDelayed({
                if (!isRinging) return@postDelayed
                listener = SpeechRecognizer.createSpeechRecognizer(s).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onResults(r: Bundle) {
                            val said = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()?.lowercase()?.trim()
                            if (said in listOf("answer", "pick up", "hello")) accept()
                            else if (said in listOf("reject", "decline", "busy")) reject()
                        }
                        override fun onError(e: Int) {}
                        override fun onReadyForSpeech(p: Bundle?) {}
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(v: Float) {}
                        override fun onBufferReceived(b: ByteArray?) {}
                        override fun onEndOfSpeech() {}
                        override fun onPartialResults(p: Bundle?) {}
                        override fun onEvent(t: Int, p: Bundle?) {}
                    })
                    startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                            RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3))
                }
                handler.postDelayed({ listener?.stopListening() }, 5000)
            }, 1000)
        } catch (e: Exception) { stopListening() }
    }

    private fun stopListening() {
        listener?.destroy()
        listener = null
        if (sco) audio.stopBluetoothSco()
        sco = false
    }

    private fun wake() {
        try {
            lock = s.getSystemService(PowerManager::class.java).newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "helmetlink:call").apply { acquire(15000) }
            val nm = s.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel("call", "Calls", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(s, 0, Intent(s, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
            nm.notify(2, Notification.Builder(s, "call")
                .setSmallIcon(android.R.drawable.stat_sys_phone_call)
                .setContentTitle("Incoming call").setCategory(Notification.CATEGORY_CALL)
                .setFullScreenIntent(open, true).build())
        } catch (e: Exception) { }
    }

    fun accept() {
        if (!isRinging) return
        stop()
        try { telecom.acceptRingingCall() } catch (e: SecurityException) { }
    }

    fun reject() {
        if (!isRinging) return
        stop()
        try { if (Build.VERSION.SDK_INT >= 28) telecom.endCall() } catch (e: SecurityException) { }
    }

    fun silence() {
        tts.stop()
        stopListening()
        try {
            if (ringBefore == null) ringBefore = audio.getStreamVolume(AudioManager.STREAM_RING)
            audio.setStreamVolume(AudioManager.STREAM_RING, 0, 0)
        } catch (e: SecurityException) { }
    }

    fun stop() {
        isRinging = false
        handler.removeCallbacksAndMessages(null)
        tts.stop()
        stopListening()
        ringBefore?.let {
            try { audio.setStreamVolume(AudioManager.STREAM_RING, it, 0) } catch (e: SecurityException) { }
        }
        ringBefore = null
        lock?.let { if (it.isHeld) it.release() }
        lock = null
        s.getSystemService(NotificationManager::class.java).cancel(2)
    }
}
