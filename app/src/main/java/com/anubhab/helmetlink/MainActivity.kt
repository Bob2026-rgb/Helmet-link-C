package com.anubhab.helmetlink

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.*
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.MotionEvent
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var device: TextView
    private lateinit var battery: TextView
    private lateinit var volume: TextView
    private lateinit var slider: SeekBar
    private lateinit var auto: Switch

    private val refresh = object : Runnable {
        override fun run() {
            update()
            handler.postDelayed(this, 1000)
        }
    }

    private var dark = true
    private lateinit var icon: BatteryIcon
    private lateinit var rootContainer: LinearLayout
    private lateinit var status: LinearLayout
    private lateinit var batteryRow: LinearLayout
    private lateinit var speedCard: LinearLayout
    private lateinit var speedText: TextView
    private var shownAuto: Boolean? = null
    private lateinit var music: LinearLayout
    private var pausedHere = false
    private lateinit var speaker: TextView
    private lateinit var mute: Button
    private lateinit var boost: TextView
    private lateinit var boostSlider: SeekBar
    private var boostOn = 0
    private var boostOff = 0

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun pick(night: String, day: String) = Color.parseColor(if (dark) night else day)
    private var line = 0

    @SuppressLint("ClickableViewAccessibility")
    private fun press(v: View) = v.setOnTouchListener { view, e ->
        val scale = when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> 0.96f
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 1f
            else -> return@setOnTouchListener false
        }
        view.animate().scaleX(scale).scaleY(scale).setDuration(90).start()
        false
    }

    private fun stroke(v: View, color: Int) =
        (v.background as GradientDrawable).setStroke(dp(1), color)

    private fun animateLayout() = TransitionManager.beginDelayedTransition(
        rootContainer, AutoTransition().apply { duration = 200 })

    private fun round(color: Int) = GradientDrawable().apply {
        setColor(color)
        setStroke(dp(1), line)
        cornerRadius = dp(20).toFloat()
    }

    companion object { private var keepOn = false }

    private fun layoutCards(on: Boolean) {
        if (on == shownAuto) return
        if (shownAuto != null) animateLayout()
        shownAuto = on
        speedCard.visibility = if (on) View.VISIBLE else View.GONE
        status.layoutParams = LinearLayout.LayoutParams(if (on) 0 else -1, -1, 1f)
            .apply { marginEnd = if (on) dp(6) else 0 }
        val pad = dp(if (on) 10 else 20)
        status.setPadding(pad, dp(16), pad, dp(16))
        // Narrow card: a tall icon only, with no percentage.
        batteryRow.gravity = if (on) Gravity.CENTER else Gravity.CENTER_VERTICAL
        batteryRow.layoutParams = LinearLayout.LayoutParams(-1, if (on) 0 else -2,
            if (on) 1f else 0f).apply { topMargin = dp(8) }
        icon.vertical = on
        icon.layoutParams = LinearLayout.LayoutParams(dp(if (on) 48 else 72), dp(if (on) 96 else 36))
        battery.visibility = if (on) View.GONE else View.VISIBLE
        battery.textSize = 52f
        battery.setPadding(dp(16), 0, 0, 0)
    }

    private lateinit var features: LinearLayout
    private var showingFeatures = false
    private var presses = 0
    private val decide = Runnable {
        val c = RideService.instance?.calls
        if (presses >= 3) c?.reject() else if (presses == 2) c?.accept() else c?.silence()
        presses = 0
    }

    private fun enableCalls() {
        val wanted = mutableListOf(Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
            Manifest.permission.ANSWER_PHONE_CALLS, Manifest.permission.RECORD_AUDIO)
        requestPermissions(wanted.toTypedArray(), 3)
    }

    // Android only shares caller details with the chosen caller ID & spam app.
    private fun askRole() {
        if (Build.VERSION.SDK_INT < 29) return
        val roles = getSystemService(RoleManager::class.java)
        if (roles.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            !roles.isRoleHeld(RoleManager.ROLE_CALL_SCREENING))
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), 4)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        if (code == 3) askRole()
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val volumeKey = e.keyCode == KeyEvent.KEYCODE_VOLUME_UP ||
            e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (volumeKey && RideService.instance?.calls?.isRinging == true &&
            getSharedPreferences("ui", MODE_PRIVATE).getBoolean("call_button_enabled", true)) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                presses++
                handler.removeCallbacks(decide)
                handler.postDelayed(decide, 650)
            }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        val systemDark = resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        dark = prefs.getBoolean("dark", systemDark)

        val bg = pick("#0F1720", "#EEF2F5")
        val card = pick("#1B2733", "#FFFFFF")
        val ink = pick("#F4F7FA", "#14212E")
        val soft = pick("#93A7BA", "#52677A")
        val accent = pick("#FFB020", "#B45F00")
        line = pick("#263545", "#DCE3EA")
        val tint = ColorStateList.valueOf(accent)

        window.statusBarColor = bg
        window.navigationBarColor = bg
        window.decorView.setBackgroundColor(bg)
        window.decorView.systemUiVisibility = if (dark) 0 else
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        fun space(view: View, parent: LinearLayout, top: Int = 12) {
            parent.addView(view, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
        }
        fun panel() = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(card)
            setPadding(dp(20), dp(16), dp(20), dp(16))
            space(this, root, 16)
        }
        fun text(parent: LinearLayout, size: Float, color: Int, words: String = "") =
            TextView(this).apply {
                text = words
                textSize = size
                setTextColor(color)
                space(this, parent, 4)
            }
        fun button(parent: LinearLayout, label: String, fill: Int, ink2: Int, action: () -> Unit) =
            Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 17f
                setTextColor(ink2)
                background = round(fill)
                stateListAnimator = null
                minHeight = dp(56)
                press(this)
                setOnClickListener { action() }
                space(this, parent)
            }

        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val title = TextView(this).apply {
            text = "HelmetLink"
            textSize = 24f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
        }
        val arrow = TextView(this).apply {
            text = ">"
            textSize = 22f
            setTextColor(accent)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "Features and settings"
        }
        header.addView(arrow, LinearLayout.LayoutParams(dp(36), dp(36)))
        press(arrow)
        val openClose = View.OnClickListener {
            showingFeatures = !showingFeatures
            animateLayout()
            arrow.animate().rotation(if (showingFeatures) 90f else 0f).setDuration(220).start()
            for (i in 1 until root.childCount) root.getChildAt(i).visibility =
                if ((root.getChildAt(i) === features) == showingFeatures) View.VISIBLE else View.GONE
            update()
        }
        arrow.setOnClickListener(openClose)
        title.setOnClickListener(openClose)
        header.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        val knob = TextView(this).apply {
            text = if (dark) "\uD83C\uDF19" else "\u2600\uFE0F"
            textSize = 18f
            gravity = Gravity.CENTER
            background = round(pick("#2E4154", "#FFE3A3"))
            translationX = if (dark) dp(36).toFloat() else 0f
        }
        val track = FrameLayout(this).apply {
            background = round(pick("#1B2733", "#D3DCE4"))
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = if (dark) "Switch to light mode" else "Switch to dark mode"
            addView(knob, FrameLayout.LayoutParams(dp(36), dp(36)))
        }
        track.setOnClickListener {
            track.isEnabled = false
            val toDark = !dark
            knob.text = if (toDark) "\uD83C\uDF19" else "\u2600\uFE0F"
            knob.animate().translationX(if (toDark) dp(36).toFloat() else 0f)
                .rotationBy(360f).setDuration(400).withEndAction {
                    prefs.edit().putBoolean("dark", toDark).apply()
                    if (!isFinishing && !isDestroyed) {
                        handler.removeCallbacks(refresh)
                        recreate()
                    }
                }
        }
        val screen = ScreenIcon(this, ink)
        fun applyScreen() {
            if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            screen.alwaysOn = keepOn
            screen.contentDescription =
                if (keepOn) "Use normal screen timeout" else "Keep screen on"
        }
        applyScreen()
        screen.setOnClickListener {
            keepOn = !keepOn
            applyScreen()
            Toast.makeText(this, if (keepOn) "Screen stays on" else "Normal screen timeout",
                Toast.LENGTH_SHORT).show()
        }
        header.addView(screen, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(8) })
        header.addView(track, LinearLayout.LayoutParams(dp(80), dp(44)))
        space(header, root, 0)

        rootContainer = root
        val cards = LinearLayout(this).apply { isBaselineAligned = false }
        space(cards, root, 16)
        status = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(card)
        }
        cards.addView(status, LinearLayout.LayoutParams(-1, -1, 1f))
        device = text(status, 14f, soft)
        batteryRow = LinearLayout(this)
        space(batteryRow, status, 8)
        icon = BatteryIcon(this, ink, accent)
        battery = TextView(this).apply {
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
        }
        batteryRow.addView(icon)
        batteryRow.addView(battery)

        speedCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = round(card)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        cards.addView(speedCard, LinearLayout.LayoutParams(0, -1, 2f).apply { marginStart = dp(6) })
        text(speedCard, 15f, soft, "Current speed")
        val readout = LinearLayout(this)
        space(readout, speedCard, 4)
        speedText = TextView(this).apply {
            textSize = 52f
            setTextColor(ink)
            typeface = Typeface.DEFAULT_BOLD
            text = "0"
        }
        readout.addView(speedText)
        readout.addView(TextView(this).apply {
            text = " km/h"
            textSize = 18f
            setTextColor(soft)
        })
        shownAuto = null
        layoutCards(RideService.instance?.auto == true)

        val sound = panel()
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        space(line, sound, 0)
        volume = TextView(this).apply {
            textSize = 18f
            setTextColor(ink)
        }
        line.addView(volume, LinearLayout.LayoutParams(0, -2, 1f))
        speaker = TextView(this).apply {
            textSize = 24f
            gravity = Gravity.CENTER
            setOnClickListener {
                RideService.instance?.toggleFull()
                update()
            }
        }
        line.addView(speaker, LinearLayout.LayoutParams(dp(52), dp(52)))
        slider = SeekBar(this)
        slider.progressTintList = tint
        slider.thumbTintList = tint
        slider.setPadding(dp(12), dp(18), dp(12), dp(18))
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                if (fromUser) RideService.instance?.chooseVolume(v)
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        space(slider, sound)

        val pair = LinearLayout(this)
        sound.addView(pair, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8)
            bottomMargin = dp(8)
        })
        fun half(view: TextView, left: Boolean) {
            view.textSize = 15f
            view.setTextColor(ink)
            view.background = round(bg)
            view.gravity = Gravity.CENTER
            view.maxLines = 1
            view.minHeight = dp(48)
            view.minimumHeight = dp(48)
            view.setPadding(dp(4), 0, dp(4), 0)
            pair.addView(view, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (left) marginEnd = dp(6) else marginStart = dp(6)
            })
        }
        boostOn = accent
        boostOff = soft
        boost = TextView(this)
        boost.text = "\u26A1 Boost +20%"
        half(boost, true)
        boost.setOnClickListener {
            val service = RideService.instance ?: return@setOnClickListener
            val on = !service.boostEnabled
            if (!service.setLoudnessBoost(on))
                Toast.makeText(this, "Audio boost not supported on this device",
                Toast.LENGTH_SHORT).show()
            update()
        }
        mute = Button(this)
        mute.isAllCaps = false
        mute.stateListAnimator = null
        mute.setOnClickListener {
            RideService.instance?.toggleMute()
            update()
        }
        half(mute, false)
        press(mute)
        press(boost)
        press(speaker)

        boostSlider = SeekBar(this)
        boostSlider.max = 60     // shown as 20 to 80
        boostSlider.progressTintList = tint
        boostSlider.thumbTintList = tint
        boostSlider.setPadding(dp(12), dp(14), dp(12), dp(14))
        boostSlider.contentDescription = "Boost level"
        boostSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, v: Int, fromUser: Boolean) {
                if (fromUser) {
                    RideService.instance?.chooseBoost(v + 20)
                    update()
                }
            }
            override fun onStartTrackingTouch(s: SeekBar) {}
            override fun onStopTrackingTouch(s: SeekBar) {}
        })
        space(boostSlider, sound, 0)

        auto = Switch(this)
        auto.text = "Raise volume at speed (uses GPS)"
        auto.setTextColor(ink)
        auto.textSize = 16f
        auto.minHeight = dp(48)
        auto.thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, soft))
        auto.setOnClickListener {
            if (auto.isChecked && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
                auto.isChecked = false
                requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION), 2)
            } else RideService.instance?.setAutoVolume(auto.isChecked)
            update()
        }
        space(auto, sound)

        music = LinearLayout(this)
        music.visibility = View.GONE
        space(music, root, 16)
        val player = getSystemService(AudioManager::class.java)
        fun key(label: String, code: Int) {
            val b = Button(this).apply {
                text = label
                isAllCaps = false
                textSize = 32f
                setTextColor(ink)
                background = round(card)
                stateListAnimator = null
                setOnClickListener {
                    pausedHere = code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && player.isMusicActive
                    player.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
                    player.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
                }
            }
            press(b)
            music.addView(b, LinearLayout.LayoutParams(0, dp(80), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        key("\u23EF\uFE0E", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        key("\u23ED\uFE0E", KeyEvent.KEYCODE_MEDIA_NEXT)

        button(root, "Test speaker", accent, pick("#14212E", "#FFFFFF")) {
            if (RideService.instance?.say("Speaker test. One, two, three. Can you hear me?") != true)
                Toast.makeText(this, "Voice not ready. Try again.", Toast.LENGTH_SHORT).show()
        }
        button(root, "Stop and close", card, ink) {
            stopService(Intent(this, RideService::class.java))
            finish()
        }
        features = featuresView(this, root, ink, soft, accent, bg, card, this.line) { enableCalls() }
        features.visibility = View.GONE
        showingFeatures = false
        space(features, root, 16)
        battery.fontFeatureSettings = "tnum"
        speedText.fontFeatureSettings = "tnum"
        volume.fontFeatureSettings = "tnum"
        if (savedInstanceState == null) {
            for (i in 0 until root.childCount) {
                val child = root.getChildAt(i)
                child.alpha = 0f
                child.translationY = dp(16).toFloat()
                child.animate().alpha(1f).translationY(0f).setDuration(220)
                    .setStartDelay(i * 40L).withLayer().start()
            }
        }
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(root)
        })

        val wanted = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) wanted += Manifest.permission.BLUETOOTH_CONNECT
        if (Build.VERSION.SDK_INT >= 33) wanted += Manifest.permission.POST_NOTIFICATIONS
        wanted += Manifest.permission.READ_PHONE_STATE
        if (wanted.any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED })
            requestPermissions(wanted.toTypedArray(), 1)
    }

    private fun allowed() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override fun onResume() {
        super.onResume()
        if (allowed()) startForegroundService(Intent(this, RideService::class.java))
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private fun update() {
        val playing = getSystemService(AudioManager::class.java).isMusicActive
        val wantMusic = if ((playing || pausedHere) && !showingFeatures) View.VISIBLE else View.GONE
        if (music.visibility != wantMusic) {
            animateLayout()
            music.visibility = wantMusic
        }
        val s = RideService.instance
        if (s == null) {
            device.text = if (allowed()) "Starting" else "Allow Nearby devices in Settings"
            return
        }
        device.text = s.deviceText
        battery.text = if (s.level in 0..100) "${s.level}%" else "--"
        icon.level = s.level
        icon.contentDescription = if (s.level in 0..100) "Battery ${s.level}%" else "Battery not available"
        if (s.level !in 0..100) device.text = "${s.deviceText}\nBattery not available"
        if (s.inCallBoostActive) device.text = "${device.text}\n\uD83D\uDCDE Call Boost (+30dB)"
        volume.text = "Media volume ${s.volume() * 100 / s.maxVolume()}%"
        slider.max = s.maxVolume()
        speaker.text = if (s.saved != null) "\uD83D\uDD0A" else "\uD83D\uDD09"
        speaker.contentDescription =
            if (s.saved != null) "Return to your volume" else "Full volume"
        mute.text = if (s.muted != null) "Unmute" else "\uD83D\uDD07 Mute"
        slider.progress = s.volume()
        auto.isChecked = s.auto
        speedText.text = "${s.speed}"
        boost.setTextColor(if (s.boostEnabled) boostOn else boostOff)
        boost.isSelected = s.boostEnabled
        boost.text = "\u26A1 Boost +${s.boostPercent}%"
        boostSlider.progress = s.boostPercent - 20
        boost.contentDescription = if (s.boostEnabled) "Boost on" else "Boost off"
        layoutCards(s.auto)
        stroke(boost, if (s.boostEnabled) boostOn else line)
        stroke(mute, if (s.muted != null) Color.parseColor("#E5484D") else line)
        stroke(status, if (s.inCallBoostActive) boostOn else line)
    }
}
