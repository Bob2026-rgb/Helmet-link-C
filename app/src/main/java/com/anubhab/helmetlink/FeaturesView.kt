package com.anubhab.helmetlink

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.View
import android.widget.*

fun featuresView(a: Activity, root: LinearLayout, ink: Int, soft: Int, accent: Int,
                 bg: Int, card: Int, line: Int, onEnable: () -> Unit): LinearLayout {
    val prefs = a.getSharedPreferences("ui", 0)
    fun dp(v: Int) = (v * a.resources.displayMetrics.density).toInt()
    fun shape(fill: Int, radius: Int, edge: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), edge)
    }
    fun column() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun label(words: String, size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
        text = words
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    fun animate() = TransitionManager.beginDelayedTransition(root, AutoTransition().apply { duration = 200 })
    fun toggle(key: String, def: Boolean) = Switch(a).apply {
        isChecked = prefs.getBoolean(key, def)
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(accent, soft))
        setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
    }

    val box = column().apply {
        background = shape(card, 20, line)
        setPadding(dp(20), dp(16), dp(20), dp(16))
    }
    box.addView(label("Rider Features & Call Control", 18f, ink, true))
    val master = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    val names = column()
    names.addView(label("Hands-Free Call Assistant", 16f, ink, true))
    names.addView(label("Announce saved callers, block spam & answer hands-free", 13f, soft))
    master.addView(names, LinearLayout.LayoutParams(0, -2, 1f))
    val main = toggle("call_assist_enabled", false)
    main.contentDescription = "Hands-Free Call Assistant"
    master.addView(main)
    box.addView(master, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

    val sub = column().apply {
        background = shape(bg, 16, line)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        visibility = if (main.isChecked) View.VISIBLE else View.GONE
    }
    fun row(title: String, key: String, info: String) {
        val r = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        r.addView(label(title, 14f, ink), LinearLayout.LayoutParams(0, -2, 1f))
        val help = label(info, 13f, soft).apply { visibility = View.GONE }
        val i = label("i", 13f, soft).apply {
            gravity = Gravity.CENTER
            background = shape(bg, 12, soft)
            contentDescription = "About $title"
            setOnClickListener {
                animate()
                help.visibility = if (help.visibility == View.GONE) View.VISIBLE else View.GONE
            }
        }
        r.addView(i, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        r.addView(toggle(key, true).apply { contentDescription = title })
        sub.addView(r, LinearLayout.LayoutParams(-1, dp(48)))
        sub.addView(help)
    }
    row("Voice Control (Answer / Reject)", "call_voice_enabled",
        "Reads saved contact name via TTS (never reads raw numbers), then listens 5s on your helmet mic. Say 'Answer' or 'Pick up' to accept (+30dB boost), or 'Reject' to decline. Ignores wind noise safely.")
    row("Volume Button Shortcuts (2x / 3x)", "call_button_enabled",
        "Briefly wakes screen when ringing so you can press Volume Up/Down 2x to answer (+30dB boost) or 3x to decline\u2014even from your pocket.")
    row("Auto-Decline Spam Calls (7s)", "call_spam_decline_enabled",
        "If an incoming call is flagged as Spam/Suspected Spam, announces 'Spam call, declining in 7 seconds' and automatically rejects it unless you answer first.")
    box.addView(sub, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

    val phone = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
    val text = column()
    text.addView(label("Phone Battery Alert", 16f, ink, true))
    text.addView(label("Speaks at 20, 15, 10 and 5%", 13f, soft))
    phone.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
    phone.addView(toggle("phone_battery_alert", true).apply {
        contentDescription = "Phone Battery Alert"
    })
    box.addView(phone, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

    main.setOnCheckedChangeListener { _, on ->
        prefs.edit().putBoolean("call_assist_enabled", on).apply()
        animate()
        sub.visibility = if (on) View.VISIBLE else View.GONE
        if (on) onEnable()
    }
    return box
}
