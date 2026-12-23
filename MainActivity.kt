
package com.example.fpsboost

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import kotlin.concurrent.thread
import kotlin.math.abs

class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var healthText: TextView
    private lateinit var overheatBanner: TextView
    private lateinit var games: Spinner
    private lateinit var fpsSpinner: Spinner
    private lateinit var healthMonitor: HealthMonitor
    private lateinit var wirelessDebugManager: WirelessDebugManager
    private lateinit var wirelessStatus: TextView
    private lateinit var pairingCodeInput: EditText

    private var packages = listOf<String>()
    private var lock120Enabled = false
    private var pairingInProgress = false

    private val prefs by lazy {
        getSharedPreferences("original", MODE_PRIVATE)
    }

    private val gameFpsPrefs by lazy {
        getSharedPreferences("game_fps_profiles", MODE_PRIVATE)
    }

    private val keys = listOf(
        "peak_refresh_rate",
        "min_refresh_rate"
    )

    private val liveHandler = Handler(Looper.getMainLooper())

    private val liveRunnable = object : Runnable {
        override fun run() {
            updateHealth()

            if (lock120Enabled) {
                applyPreferredWindowRate(120f)
            }

            if (::wirelessDebugManager.isInitialized &&
                wirelessDebugManager.getState() ==
                WirelessDebugState.CONNECTED &&
                !wirelessDebugManager.hasConnection()
            ) {
                wirelessStatus.text = "ADB connection lost."
            }

            liveHandler.postDelayed(this, 2000L)
        }
    }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)

        healthMonitor = HealthMonitor(this)
        wirelessDebugManager = WirelessDebugManager(this)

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

        fun button(
            text: String,
            action: () -> Unit
        ) = Button(this).apply {

            this.text = text
            setOnClickListener { action() }
            isAllCaps = false
            textSize = 17f
            setTextColor(Color.WHITE)

            val shape = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.rgb(91, 33, 182),
                    Color.rgb(8, 145, 178)
                )
            ).apply {
                cornerRadius = 36f
            }

            background = RippleDrawable(
                ColorStateList.valueOf(Color.WHITE),
                shape,
                null
            )

            stateListAnimator = null

            layoutParams = LinearLayout.LayoutParams(
                -1,
                -2
            ).apply {
                setMargins(0, 10, 0, 10)
            }

            setOnTouchListener { view, event ->
                val pressed =
                    event.action == MotionEvent.ACTION_DOWN ||
                    event.action == MotionEvent.ACTION_MOVE

                val scale = if (pressed) 0.95f else 1f

                view.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(100)
                    .start()

                false
            }

            box.addView(this)
        }

        fun input(
            hintText: String,
            inputType: Int
        ) = EditText(this).apply {

            hint = hintText
            this.inputType = inputType
            textSize = 16f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.LTGRAY)
            setPadding(24, 18, 24, 18)

            background = GradientDrawable().apply {
                cornerRadius = 18f
                setColor(Color.rgb(22, 30, 48))
                setStroke(2, Color.rgb(34, 211, 238))
            }

            layoutParams = LinearLayout.LayoutParams(
                -1,
                -2
            ).apply {
                setMargins(0, 8, 0, 8)
            }

            box.addView(this)
        }

        val title = label("⚡ FPS BOOST").apply {
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(34, 211, 238))
        }

        ObjectAnimator.ofFloat(
            title,
            "alpha",
            1f,
            0.55f
        ).apply {
            duration = 1200
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        // Device Health

        label("Device Health & Overheat Check (Live)")

        overheatBanner = TextView(this).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(28, 20, 28, 20)

            background = GradientDrawable().apply {
                cornerRadius = 24f
                setColor(Color.rgb(185, 28, 28))
            }

            visibility = View.GONE

            layoutParams = LinearLayout.LayoutParams(
                -1,
                -2
            ).apply {
                setMargins(0, 0, 0, 16)
            }

            box.addView(this)
        }

        healthText = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.rgb(226, 232, 240))
            setPadding(32, 28, 32, 28)

            background = GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.rgb(22, 30, 48))
                setStroke(2, Color.rgb(34, 211, 238))
            }

            layoutParams = LinearLayout.LayoutParams(
                -1,
                -2
            ).apply {
                setMargins(0, 0, 0, 12)
            }

            box.addView(this)
        }

        // Refresh Rate

        label("Screen refresh rate lock")

        val lockSwitch = Switch(this).apply {
            text = "Lock to 120 Hz"
            setTextColor(Color.WHITE)

            setOnCheckedChangeListener { _, checked ->
                lock120Enabled = checked

                if (checked) {
                    setRate(resolve120Hz())
                } else {
                    restore()
                }
            }
        }

        box.addView(lockSwitch)

        // Game Selector

        label("Game")

        val launcher = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)

        val apps = packageManager
            .queryIntentActivities(launcher, 0)
            .filter {
                it.activityInfo.packageName != packageName
            }
            .distinctBy {
                it.activityInfo.packageName
            }
            .sortedBy {
                it.loadLabel(packageManager)
                    .toString()
                    .lowercase()
            }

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
            val shown = apps.filter {
                all || isGame(it.activityInfo.applicationInfo)
            }

            packages = shown.map {
                it.activityInfo.packageName
            }

            games.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                shown.map {
                    it.loadLabel(packageManager).toString()
                }
            )

            empty.visibility =
                if (shown.isEmpty()) View.VISIBLE else View.GONE
        }

        showAll.setOnCheckedChangeListener { _, checked ->
            fill(checked)
        }

        box.addView(games)
        box.addView(empty)
        box.addView(showAll)

        fill(false)

        // FPS Profiles

        label("Target FPS Profile (60 / 90 / 120)")

        val fpsOptions = listOf(120, 90, 60)

        fpsSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                fpsOptions.map { "$it FPS" }
            )
        }

        box.addView(fpsSpinner)

        button("Save FPS Profile for Game") {
            val pkg = packages.getOrNull(
                games.selectedItemPosition
            ) ?: return@button

            val targetFps =
                fpsOptions[fpsSpinner.selectedItemPosition]

            gameFpsPrefs.edit()
                .putInt(pkg, targetFps)
                .apply()

            showStatus("Saved $targetFps FPS profile for $pkg")
        }

        button("Launch Selected Game") {
            launchSelectedGame()
        }

        if (Build.VERSION.SDK_INT >= 33) {
            button("Boost game (root optional)") {
                gameRoot(
                    "cmd game set --downscale 0.7",
                    "cmd game mode performance"
                )
            }

            button("Reset game (root optional)") {
                gameRoot("cmd game reset")
            }
        }

        // Wireless Debugging

        label("Wireless ADB")

        val wirelessDescription = TextView(this).apply {
            text = "Enable Wireless Debugging in Developer Options. " +
                "Open 'Pair device with pairing code' on Android, " +
                "then enter the six-digit code below."
            textSize = 14f
            setTextColor(Color.rgb(203, 213, 225))
            setPadding(0, 0, 0, 16)
            box.addView(this)
        }

        wirelessStatus = TextView(this).apply {
            text = wirelessDebugManager.getStatusMessage()
            textSize = 15f
            setTextColor(Color.rgb(34, 211, 238))
            setPadding(24, 24, 24, 24)

            background = GradientDrawable().apply {
                cornerRadius = 20f
                setColor(Color.rgb(22, 30, 48))
                setStroke(2, Color.rgb(34, 211, 238))
            }

            layoutParams = LinearLayout.LayoutParams(
                -1,
                -2
            ).apply {
                setMargins(0, 8, 0, 12)
            }

            box.addView(this)
        }

        button("Open Wireless Debugging Settings") {
            val opened =
                wirelessDebugManager.openWirelessDebuggingSettings()

            refreshWirelessStatus()

            if (!opened) {
                showStatus("Could not open Wireless Debugging settings.")
            }
        }

        pairingCodeInput = input(
            "Enter six-digit pairing code",
            InputType.TYPE_CLASS_NUMBER or
                InputType.TYPE_NUMBER_VARIATION_PASSWORD
        ).apply {
            filters = arrayOf(
                android.text.InputFilter.LengthFilter(6)
            )
        }

        button("Pair Device") {
            if (pairingInProgress) {
                showStatus("Pairing is already in progress.")
                return@button
            }

            val code = pairingCodeInput.text.toString().trim()

            if (code.length != 6 ||
                !code.all { it in '0'..'9' }
            ) {
                showStatus("Enter the six-digit Android pairing code.")
                return@button
            }

            pairingInProgress = true
            pairingCodeInput.isEnabled = false

            wirelessStatus.text = "Starting wireless pairing..."

            wirelessDebugManager.pairWithCode(
                code = code,

                onStatus = { message ->
                    wirelessStatus.text = message
                },

                onComplete = { success, message ->
                    pairingInProgress = false
                    pairingCodeInput.isEnabled = true

                    wirelessStatus.text =
                        wirelessDebugManager.getStatusMessage()

                    showStatus(message)

                    if (success) {
                        pairingCodeInput.text.clear()
                    }
                }
            )
        }

        button("Disconnect Wireless ADB") {
            if (pairingInProgress) {
                showStatus(
                    "Wait for the current pairing attempt to finish."
                )
                return@button
            }

            wirelessDebugManager.disconnect()
            pairingCodeInput.text.clear()

            refreshWirelessStatus()
            showStatus("Wireless ADB disconnected.")
        }

        // Other Settings

        button("Open Battery / Performance Settings") {
            startActivity(
                Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
            )
        }

        button("Restore my screen settings") {
            lockSwitch.isChecked = false
            restore()
        }

        status = label("Ready — live monitoring active.")

        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.rgb(11, 15, 26))
                addView(box)
            }
        )

        // Entry animations

        for (i in 0 until box.childCount) {
            val view = box.getChildAt(i)
            val finalAlpha = view.alpha

            view.alpha = 0f
            view.translationY = 80f

            if (view === title) {
                view.animate()
                    .translationY(0f)
                    .setDuration(350)
                    .start()

                view.alpha = finalAlpha
            } else {
                view.animate()
                    .alpha(finalAlpha)
                    .translationY(0f)
                    .setStartDelay(i * 40L)
                    .setDuration(350)
                    .start()
            }
        }

        updateHealth()
        refreshWirelessStatus()
    }

    override fun onResume() {
        super.onResume()

        liveHandler.removeCallbacks(liveRunnable)
        liveHandler.post(liveRunnable)

        if (::wirelessDebugManager.isInitialized) {
            refreshWirelessStatus()
        }
    }

    override fun onPause() {
        super.onPause()
        liveHandler.removeCallbacks(liveRunnable)
    }

    override fun onDestroy() {
        liveHandler.removeCallbacks(liveRunnable)

        if (::wirelessDebugManager.isInitialized) {
            wirelessDebugManager.close()
        }

        super.onDestroy()
    }

    private fun refreshWirelessStatus() {
        if (::wirelessStatus.isInitialized &&
            ::wirelessDebugManager.isInitialized
        ) {
            wirelessStatus.text =
                wirelessDebugManager.getStatusMessage()
        }
    }

    private fun resolve120Hz(): Float {
        val supported =
            display?.supportedModes?.map { it.refreshRate }
                ?: listOf(60f)

        return supported.firstOrNull {
            abs(it - 120f) < 1f
        } ?: supported.maxOrNull() ?: 60f
    }

    private fun applyPreferredWindowRate(rate: Float) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val params = window.attributes

            if (params.preferredRefreshRate != rate) {
                params.preferredRefreshRate = rate
                window.attributes = params
            }
        }
    }

    private fun updateHealth() {
        val snap = healthMonitor.readSnapshot()

        val tempStr = snap.batteryTempC?.let {
            String.format("%.1f °C", it)
        } ?: "N/A"

        val headroomStr = snap.thermalHeadroom?.let {
            String.format("%.2f", it)
        } ?: "N/A"

        val storageStr = String.format(
            "%.1f / %.1f GB free",
            snap.freeStorageGb,
            snap.totalStorageGb
        )

        val ramStr =
            "${snap.availRamMb} / ${snap.totalRamMb} MB free" +
                if (snap.lowMemory) " (LOW)" else ""

        healthText.text = """
            Thermal: ${healthMonitor.thermalLabel(snap.thermalStatus)} (Headroom: $headroomStr)
            Battery: ${snap.batteryLevel}% | $tempStr | ${if (snap.isCharging) "Charging" else "Discharging"}
            RAM: $ramStr
            Storage: $storageStr
            CPU Cores: ${snap.cpuCores} | Refresh Rate: ${snap.currentRefreshRate.toInt()} Hz
        """.trimIndent()

        if (healthMonitor.isOverheating(snap)) {
            overheatBanner.text =
                "⚠ Overheat Warning: Let your device cool down before gaming."

            overheatBanner.visibility = View.VISIBLE
        } else {
            overheatBanner.visibility = View.GONE
        }
    }

    @Suppress("DEPRECATION")
    private fun isGame(app: ApplicationInfo) =
        app.category == ApplicationInfo.CATEGORY_GAME ||
            (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0

    private fun ensureWriteSettings(): Boolean {
        if (Settings.System.canWrite(this)) {
            return true
        }

        showStatus(
            "Grant 'Modify system settings' for FPS Boost, then tap again."
        )

        val intent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:$packageName")
        )

        startActivity(intent)
        return false
    }

    private fun setRate(rate: Float) {
        if (!ensureWriteSettings()) return

        try {
            for (key in keys) {
                if (!prefs.contains(key)) {
                    val current =
                        Settings.System.getString(contentResolver, key)
                            ?: "null"

                    prefs.edit()
                        .putString(key, current)
                        .apply()
                }
            }

            for (key in keys) {
                Settings.System.putFloat(
                    contentResolver,
                    key,
                    rate
                )
            }

            applyPreferredWindowRate(rate)

            showStatus(
                "Requested ${rate.toInt()} Hz lock (subject to OEM/thermal limits)."
            )

            updateHealth()

        } catch (e: Exception) {
            showStatus(
                "Phone blocked direct rate change: ${e.message}"
            )
        }
    }

    private fun restore() {
        lock120Enabled = false
        applyPreferredWindowRate(0f)

        if (!ensureWriteSettings()) return

        try {
            for (key in keys) {
                val old = prefs.getString(key, null) ?: continue

                if (old == "null") {
                    Settings.System.putString(
                        contentResolver,
                        key,
                        null
                    )
                } else {
                    Settings.System.putString(
                        contentResolver,
                        key,
                        old
                    )
                }
            }

            prefs.edit().clear().apply()

            showStatus("Screen settings restored.")
            updateHealth()

        } catch (e: Exception) {
            showStatus("Restore failed: ${e.message}")
        }
    }

    private fun launchSelectedGame() {
        val pkg = packages.getOrNull(
            games.selectedItemPosition
        ) ?: return

        val targetFps = gameFpsPrefs.getInt(pkg, 120)

        if (targetFps == 120 &&
            Settings.System.canWrite(this)
        ) {
            setRate(resolve120Hz())
        }

        val launchIntent =
            packageManager.getLaunchIntentForPackage(pkg)

        if (launchIntent != null) {
            startActivity(launchIntent)
            showStatus("Launched $pkg ($targetFps FPS profile)")
        } else {
            showStatus("Could not launch $pkg")
        }
    }

    private fun gameRoot(vararg commands: String) {
        val pkg = packages.getOrNull(
            games.selectedItemPosition
        ) ?: return

        thread {
            val result = try {
                val full = commands.joinToString(" && ") {
                    "$it $pkg"
                }

                val process = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "$full 2>&1")
                )

                val out = process.inputStream
                    .bufferedReader()
                    .readText()
                    .trim()

                if (process.waitFor() == 0) {
                    (if (out.isNotEmpty()) "$out\n" else "") +
                        "Done. Close and reopen the game."
                } else {
                    "Root access unavailable or denied. " +
                        "Use standard boost/launch controls."
                }

            } catch (_: Exception) {
                "Device is not rooted. Standard health checks " +
                    "and refresh-rate controls still work."
            }

            runOnUiThread {
                showStatus(result)
            }
        }
    }

    private fun showStatus(text: String) {
        status.text = text

        status.alpha = 0f

        status.animate()
            .alpha(1f)
            .setDuration(350)
            .start()
    }
}
