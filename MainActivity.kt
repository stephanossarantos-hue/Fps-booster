package com.example.fpsboost

import android.app.Activity
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.MotionEvent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.*
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var games: Spinner
    private var packages = listOf<String>()
    private val prefs by lazy { getSharedPreferences("original", MODE_PRIVATE) }
    private val keys = listOf("peak_refresh_rate", "min_refresh_rate")

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
            setBackgroundColor(Color.rgb(11, 15, 26))
        }
        fun label(text: String) = TextView(this).apply {
            this.text = text
            textSize = 18f
            setTextColor(Color.WHITE)
            setPadding(0, 32, 0, 16)
            box.addView(this)
        }
        fun button(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text
            setOnClickListener { action() }
            isAllCaps = false
            textSize = 17f
            setTextColor(Color.WHITE)
            val shape = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(91, 33, 182), Color.rgb(8, 145, 178))
            ).apply { cornerRadius = 36f }
            background = RippleDrawable(ColorStateList.valueOf(Color.WHITE), shape, null)
            stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, 10, 0, 10) }
            // Shrink while pressed, spring back on release
            setOnTouchListener { view, event ->
                val pressed = event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE
                val scale = if (pressed) 0.95f else 1f
                view.animate().scaleX(scale).scaleY(scale).setDuration(100).start()
                false
            }
            box.addView(this)
        }

        val title = label("⚡ FPS BOOST").apply {
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(34, 211, 238))
        }
        ObjectAnimator.ofFloat(title, "alpha", 1f, 0.55f).apply {
            duration = 1200
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        label("Screen refresh rate")
        // Only show rates this screen supports
        val supported = display!!.supportedModes.map { it.refreshRate }
        for (target in listOf(60, 90, 120, 144)) {
            val rate = supported.firstOrNull { abs(it - target) < 1f } ?: continue
            button("$target Hz") { setRate(rate) }
        }

        label("Game")
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != packageName }
            .distinctBy { it.activityInfo.packageName }
            .sortedBy { it.loadLabel(packageManager).toString().lowercase() }
        games = Spinner(this)
        val showAll = Switch(this).apply {
            text = "Show all apps"
            setTextColor(Color.WHITE)
        }
        val empty = TextView(this).apply {
            text = "No games found. Turn on Show all apps."
            setTextColor(Color.LTGRAY)
        }
        fun fill(all: Boolean) {
            val shown = apps.filter { all || isGame(it.activityInfo.applicationInfo) }
            packages = shown.map { it.activityInfo.packageName }
            games.adapter = ArrayAdapter(
                this, android.R.layout.simple_spinner_dropdown_item,
                shown.map { it.loadLabel(packageManager).toString() }
            )
            empty.visibility = if (shown.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        }
        showAll.setOnCheckedChangeListener { _, checked -> fill(checked) }
        box.addView(games)
        box.addView(empty)
        box.addView(showAll)
        fill(false)

        if (Build.VERSION.SDK_INT >= 33) {
            button("Boost game (lower resolution)") {
                game("cmd game set --downscale 0.7", "cmd game mode performance")
            }
            button("Reset game") { game("cmd game reset") }
        } else {
            label("Game boost needs Android 13 or newer.")
        }

        button("Restore my screen settings") { restore() }
        status = label("Start Shizuku, then pick an option.")
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.rgb(11, 15, 26))
            addView(box)
        })

        // Slide everything in, one item after another
        for (i in 0 until box.childCount) {
            val view = box.getChildAt(i)
            val finalAlpha = view.alpha
            view.alpha = 0f
            view.translationY = 80f
            if (view === title) {
                view.animate().translationY(0f).setDuration(350).start()
                view.alpha = finalAlpha
            } else {
                view.animate().alpha(finalAlpha).translationY(0f)
                    .setStartDelay(i * 50L).setDuration(350).start()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun isGame(app: ApplicationInfo) =
        app.category == ApplicationInfo.CATEGORY_GAME ||
            (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0

    private fun setRate(rate: Float) = task {
        // Remember the original values once, so Restore can put them back
        for (key in keys) {
            if (!prefs.contains(key)) {
                prefs.edit().putString(key, sh("settings get system $key")).apply()
            }
        }
        for (key in keys) sh("settings put system $key $rate")
        "Asked your phone to stay at ${rate.toInt()} Hz."
    }

    private fun restore() = task {
        for (key in keys) {
            val old = prefs.getString(key, null) ?: continue
            if (old == "null") sh("settings delete system $key")
            else sh("settings put system $key $old")
        }
        prefs.edit().clear().apply()
        "Screen settings restored."
    }

    private fun game(vararg commands: String) {
        val pkg = packages.getOrNull(games.selectedItemPosition) ?: return
        task {
            commands.joinToString("\n") { sh("$it $pkg") } + "\nDone. Close and reopen the game."
        }
    }

    private fun task(work: () -> String) {
        if (!Shizuku.pingBinder()) {
            status.text = "Open Shizuku and press Start first."
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            status.text = "Tap Allow, then press the button again."
            return
        }
        thread {
            val result = try { work() } catch (e: Exception) { "Failed: ${e.message}" }
            runOnUiThread {
                status.text = result
                status.alpha = 0f
                status.animate().alpha(1f).setDuration(400).start()
            }
        }
    }

    private fun sh(command: String): String {
        val method = Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java
        )
        method.isAccessible = true
        val process = method.invoke(null, arrayOf("sh", "-c", "$command 2>&1"), null, null) as Process
        val output = process.inputStream.bufferedReader().readText().trim()
        check(process.waitFor() == 0) { output }
        return output
    }
}
