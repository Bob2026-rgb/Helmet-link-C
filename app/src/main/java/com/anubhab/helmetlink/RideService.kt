package com.anubhab.helmetlink

import android.annotation.SuppressLint
import android.app.*
import android.bluetooth.*
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.os.*
import android.speech.tts.TextToSpeech
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager

class RideService : Service() {
    companion object { var instance: RideService? = null }

    var boostEnabled: Boolean = false
    var boostPercent = 20    // slider level, 20 to 80
    private var loudnessEnhancer: LoudnessEnhancer? = null
    var inCallBoostActive: Boolean = false
    private var callListener: Any? = null
    private var musicBefore = 0
    private var voiceBefore = 0
    var calls: CallAssistant? = null
    private var phoneBattery: PhoneBatteryAlert? = null
    var deviceText = "Looking for your earphones"
    var level = -1
    var speed = 0
    var auto = false
    private var base = 0
    private var lastSet = 0
    private var lastBoost = 0
    var saved: Int? = null   // volume to return to after full volume
    var muted: Int? = null   // volume to return to after mute
    private var warned = 100
    private var lastDevice = ""
    private var lastFix = 0L
    private var ready = false
    private lateinit var tts: TextToSpeech
    private lateinit var audio: AudioManager
    private var adapter: BluetoothAdapter? = null
    private val profiles = mutableMapOf<Int, BluetoothProfile>()
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            readDevice()
            if (inCallBoostActive) {
                if (profiles.size == 2 && !headsetConnected()) endCallBoost()
            }
            if (inCallBoostActive) { handler.postDelayed(this, 2000); return }
            if (volume() != maxVolume()) saved = null
            if (volume() != 0) muted = null
            if (SystemClock.elapsedRealtime() - lastFix > 10000) speed = 0
            adjustVolume()
            handler.postDelayed(this, 2000)
        }
    }

    private val bt = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
            if (instance == null) adapter?.closeProfileProxy(p, proxy) else profiles[p] = proxy
        }
        override fun onServiceDisconnected(p: Int) { profiles.remove(p) }
    }

    private val gps = object : LocationListener {
        override fun onLocationChanged(l: Location) {
            if (l.hasSpeed()) {
                speed = (l.speed * 3.6f).toInt()
                lastFix = SystemClock.elapsedRealtime()
            }
        }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Needed on old Android")
        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        audio = getSystemService(AudioManager::class.java)
        adapter = getSystemService(BluetoothManager::class.java).adapter
        adapter?.getProfileProxy(this, bt, BluetoothProfile.A2DP)
        adapter?.getProfileProxy(this, bt, BluetoothProfile.HEADSET)
        tts = TextToSpeech(this) { ready = it == TextToSpeech.SUCCESS }
        calls = CallAssistant(this, tts)
        phoneBattery = PhoneBatteryAlert(this, tts) { ready }.also { it.start() }
        base = volume()
        lastSet = base
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("ride", "Ride", NotificationManager.IMPORTANCE_LOW))
        foreground(false)
        val p = getSharedPreferences("ui", MODE_PRIVATE)
        if (p.contains("call_music")) {
            inCallBoostActive = true
            getSharedPreferences("ui", MODE_PRIVATE).edit()
                .putInt("call_music", musicBefore).putInt("call_voice", voiceBefore).apply()
            musicBefore = p.getInt("call_music", 0)
            voiceBefore = p.getInt("call_voice", 0)
        }
        loudnessEnhancer = try { LoudnessEnhancer(0) } catch (e: Exception) { null }
        boostPercent = getSharedPreferences("ui", MODE_PRIVATE).getInt("boost_percent", 20)
        setLoudnessBoost(getSharedPreferences("ui", MODE_PRIVATE)
            .getBoolean("loudness_boost", false))
        handler.post(tick)
    }

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        try { foreground(auto) } catch (e: Exception) { }
        listenForCalls()
        return START_NOT_STICKY
    }

    private fun has(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun btAllowed() = Build.VERSION.SDK_INT < 31 ||
        has(android.Manifest.permission.BLUETOOTH_CONNECT)

    @Suppress("DEPRECATION")
    private fun listenForCalls() {
        if (callListener != null) return
        if (!has(android.Manifest.permission.READ_PHONE_STATE)) {
            endCallBoost()
            return
        }
        val phone = getSystemService(TelephonyManager::class.java)
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                val c = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onCall(state)
                }
                phone.registerTelephonyCallback(mainExecutor, c)
                callListener = c
            } else {
                val l = object : PhoneStateListener() {
                    override fun onCallStateChanged(state: Int, number: String?) = onCall(state)
                }
                phone.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                callListener = l
            }
        } catch (e: SecurityException) { }
    }

    @SuppressLint("MissingPermission")
    private fun headsetConnected() = try {
        profiles.values.any { it.connectedDevices.isNotEmpty() }
    } catch (e: SecurityException) { false }

    private fun onCall(state: Int) {
        if (state == TelephonyManager.CALL_STATE_RINGING) {
            if (!inCallBoostActive && headsetConnected()) calls?.ringing()
            return
        }
        calls?.stop()
        if (state == TelephonyManager.CALL_STATE_OFFHOOK && inCallBoostActive) {
            try {
                loudnessEnhancer?.setTargetGain(3000)
                loudnessEnhancer?.setEnabled(true)
            } catch (e: Exception) { }
        } else if (state == TelephonyManager.CALL_STATE_OFFHOOK && headsetConnected()) {
            musicBefore = volume()
            voiceBefore = audio.getStreamVolume(AudioManager.STREAM_VOICE_CALL)
            inCallBoostActive = true
            tts.stop()
            setCallVolume(maxVolume(), audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL))
            if (loudnessEnhancer == null)
                loudnessEnhancer = try { LoudnessEnhancer(0) } catch (e: Exception) { null }
            try {
                loudnessEnhancer?.setTargetGain(3000)
                loudnessEnhancer?.setEnabled(true)
            } catch (e: Exception) { }
        } else if (state == TelephonyManager.CALL_STATE_IDLE) endCallBoost()
    }

    private fun setCallVolume(music: Int, voice: Int) {
        try {
            audio.setStreamVolume(AudioManager.STREAM_VOICE_CALL, voice, 0)
            setVolume(music)
        } catch (e: SecurityException) { }
    }

    private fun endCallBoost() {
        if (!inCallBoostActive) return
        inCallBoostActive = false
        getSharedPreferences("ui", MODE_PRIVATE).edit()
            .remove("call_music").remove("call_voice").apply()
        setCallVolume(musicBefore, voiceBefore)
        setLoudnessBoost(boostEnabled)   // back to your own boost setting
        lastBoost = -1
    }

    private fun foreground(location: Boolean) {
        val n = Notification.Builder(this, "ride")
            .setContentTitle("HelmetLink is running")
            .setSmallIcon(android.R.drawable.stat_sys_headset)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            if (location) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            if (Build.VERSION.SDK_INT >= 30 && has(android.Manifest.permission.RECORD_AUDIO) &&
                getSharedPreferences("ui", MODE_PRIVATE).getBoolean("call_assist_enabled", false)) {
                try {
                    startForeground(1, n, type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    return
                } catch (e: Exception) { }
            }
            startForeground(1, n, type)
        } else startForeground(1, n)
    }

    // The activity asks for location permission before turning this on.
    @SuppressLint("MissingPermission")
    fun setAutoVolume(on: Boolean) {
        if (on == auto) return
        auto = on
        try { foreground(on) } catch (e: Exception) {
            auto = false
            return
        }
        val lm = getSystemService(LocationManager::class.java)
        if (on) {
            base = volume()
            lastSet = base
            lastBoost = 0
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, gps)
        } else {
            lm.removeUpdates(gps)
            speed = 0
            setVolume(base)
        }
    }

    fun chooseBoost(percent: Int) {
        boostPercent = percent.coerceIn(20, 80)
        getSharedPreferences("ui", MODE_PRIVATE).edit()
            .putInt("boost_percent", boostPercent).apply()
        if (boostEnabled) setLoudnessBoost(true)
    }

    // Millibels: 20 = +10 dB, 60 = +15 dB, 80 = +30 dB
    private fun boostGain() =
        if (boostPercent <= 60) 1000 + (boostPercent - 20) * 500 / 40
        else 1500 + (boostPercent - 60) * 1500 / 20

    // Returns false if the phone doesn't accept the effect.
    fun setLoudnessBoost(enabled: Boolean): Boolean {
        if (inCallBoostActive) {   // save the choice, apply it after the call
            boostEnabled = enabled
            getSharedPreferences("ui", MODE_PRIVATE).edit()
                .putBoolean("loudness_boost", enabled).apply()
            return true
        }
        val ok = try {
            loudnessEnhancer?.let {
                it.setTargetGain(if (enabled) boostGain() else 0)
                it.setEnabled(enabled) == AudioEffect.SUCCESS
            } ?: false
        } catch (e: Exception) { false }
        boostEnabled = enabled && ok
        getSharedPreferences("ui", MODE_PRIVATE).edit()
            .putBoolean("loudness_boost", boostEnabled).apply()
        return ok
    }

    fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
    fun maxVolume() = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    private fun level() = if (auto) base else volume()

    private fun goBack(old: Int) {
        base = old
        setVolume(old)
        lastBoost = -1   // lets auto volume apply its boost again
    }

    fun toggleFull() {
        if (inCallBoostActive) return
        val old = saved
        if (old == null) {
            saved = muted ?: level()
            muted = null
            base = maxVolume()
            setVolume(base)
        } else {
            saved = null
            goBack(old)
        }
    }

    fun toggleMute() {
        if (inCallBoostActive) return
        val old = muted
        if (old == null) {
            muted = saved ?: level()   // unmuting never jumps back to 100%
            saved = null
            base = 0
            setVolume(0)
        } else {
            muted = null
            goBack(old)
        }
    }

    fun chooseVolume(v: Int) {
        if (inCallBoostActive) {   // lower the call without changing your normal level
            val voiceMax = audio.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
            setCallVolume(v, (v * voiceMax + maxVolume() / 2) / maxVolume())
            return
        }
        saved = null
        muted = null
        base = v
        setVolume(v)
    }

    private fun setVolume(v: Int) {
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        lastSet = volume()
    }

    private fun adjustVolume() {
        if (!auto || muted != null) return   // never unmute by itself
        val now = volume()
        if (now != lastSet) {   // phone buttons move the floor by the same amount
            base = (base + now - lastSet).coerceIn(0, maxVolume())
            lastSet = now
        }
        val boost = when {
            speed >= 50 -> maxVolume() / 5
            speed >= 30 -> maxVolume() / 10
            else -> 0
        }
        // Only act when the speed band changes, so a manual change sticks.
        if (boost == lastBoost) return
        lastBoost = boost
        // Never below the floor, and the boost stops at 85% of maximum.
        setVolume(maxOf(base, minOf(base + boost, maxVolume() * 85 / 100)))
    }

    fun say(words: String) = ready && !inCallBoostActive &&
        tts.speak(words, TextToSpeech.QUEUE_FLUSH, null, "msg") == TextToSpeech.SUCCESS

    @SuppressLint("MissingPermission")
    private fun readDevice() {
        val d = if (btAllowed() && adapter?.isEnabled == true)
            profiles.values.flatMap { it.connectedDevices }.firstOrNull() else null
        if (d == null) {
            deviceText = "No Bluetooth audio device connected"
            level = -1
            return
        }
        deviceText = "Connected to ${d.name}"
        if (d.address != lastDevice) {
            lastDevice = d.address
            warned = 100
        }
        level = try {
            d.javaClass.getMethod("getBatteryLevel").invoke(d) as Int
        } catch (e: Exception) { -1 }
        if (level > 20) warned = 100
        if (level !in 0..100) return
        val step = listOf(5, 10, 15, 20).firstOrNull { level <= it } ?: return
        if (step < warned && volume() > 0 && say("Low battery. $level percent left.")) warned = step
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        endCallBoost()
        (callListener)?.let {
            val phone = getSystemService(TelephonyManager::class.java)
            if (Build.VERSION.SDK_INT >= 31) phone.unregisterTelephonyCallback(it as TelephonyCallback)
            else @Suppress("DEPRECATION") phone.listen(it as PhoneStateListener, PhoneStateListener.LISTEN_NONE)
        }
        if (auto) {
            getSystemService(LocationManager::class.java).removeUpdates(gps)
            setVolume(base)
        }
        profiles.forEach { (id, proxy) -> adapter?.closeProfileProxy(id, proxy) }
        phoneBattery?.stop()
        calls?.stop()
        tts.stop()
        tts.shutdown()
        try { loudnessEnhancer?.release() } catch (e: Exception) { }
        loudnessEnhancer = null
        super.onDestroy()
    }
}
