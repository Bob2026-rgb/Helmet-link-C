package com.anubhab.helmetlink

import android.content.*
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech

// Separate from the earphone alerts: own toggle, own thresholds.
class PhoneBatteryAlert(private val s: RideService, private val tts: TextToSpeech,
                        private val ready: () -> Boolean) {
    private val prefs = s.getSharedPreferences("ui", Context.MODE_PRIVATE)
    private val audio = s.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val levels = listOf(20, 15, 10, 5)
    private var percent = -1
    private var charging = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return
            percent = level * 100 / scale
            charging = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
            check()
        }
    }
    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "phone_battery_alert") check()
    }
    private val retry = Runnable { check() }

    fun start() {
        prefs.registerOnSharedPreferenceChangeListener(changed)
        s.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    fun stop() {
        handler.removeCallbacks(retry)
        prefs.unregisterOnSharedPreferenceChangeListener(changed)
        s.unregisterReceiver(receiver)
    }

    private fun busy() = !ready() || tts.isSpeaking || s.inCallBoostActive ||
        s.calls?.isRinging == true || audio.mode != AudioManager.MODE_NORMAL ||
        audio.getStreamVolume(AudioManager.STREAM_MUSIC) == 0

    private fun check() {
        handler.removeCallbacks(retry)
        if (percent < 0) return
        val done = prefs.getStringSet("phone_battery_done", emptySet())!!.toMutableSet()
        // Re-arm a level once charged above it (5% margin if charged while the app was closed).
        if (done.removeAll { percent > it.toInt() && (charging || percent >= it.toInt() + 5) })
            save(done)
        if (charging || !prefs.getBoolean("phone_battery_alert", true)) return
        val due = levels.filter { percent <= it }.map { it.toString() }
        if (due.isEmpty() || done.contains(due.last())) return
        if (busy() || tts.speak("Phone battery is at $percent percent.",
                TextToSpeech.QUEUE_ADD, null, "phone") != TextToSpeech.SUCCESS) {
            handler.postDelayed(retry, 5000)   // only while an alert is waiting
            return
        }
        done.addAll(due)
        save(done)
    }

    private fun save(done: Set<String>) =
        prefs.edit().putStringSet("phone_battery_done", done).apply()
}
