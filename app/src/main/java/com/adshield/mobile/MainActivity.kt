package com.adshield.mobile

import android.app.Activity
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.content.pm.PackageManager
import android.os.Build
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.graphics.Color
import android.util.TypedValue

data class AppChoice(val packageName: String, val label: String, val recommended: Boolean)

class MainActivity : Activity() {
    private val requestVpn = 1001
    private val choices = mutableListOf<AppChoice>()
    private val checks = mutableMapOf<String, CheckBox>()
    private lateinit var status: TextView
    private lateinit var stats: TextView
    private lateinit var appList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        loadApps()
        refreshStatus()
    }

    private fun buildScreen() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
            setBackgroundColor(Color.rgb(16, 24, 39))
        }
        val title = TextView(this).apply {
            text = "🛡  AdShield"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            text = "Protection is OFF"
            setTextColor(Color.rgb(180, 220, 190))
            textSize = 19f
            gravity = Gravity.CENTER
            setPadding(0, pad, 0, pad / 2)
        }
        stats = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, pad)
        }
        val heading = TextView(this).apply {
            text = "Choose apps to protect"
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(0, pad / 2, 0, pad / 2)
        }
        val hint = TextView(this).apply {
            text = "Select the short-drama apps and browsers that should use AdShield. Other apps will use your normal connection."
            setTextColor(Color.LTGRAY)
            textSize = 13f
            setPadding(0, 0, 0, pad / 2)
        }
        appList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            addView(appList)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }
        val start = Button(this).apply {
            text = "Enable protection"
            setOnClickListener { saveAndStart() }
        }
        val stop = Button(this).apply {
            text = "Stop protection"
            setOnClickListener {
                startService(Intent(this@MainActivity, AdShieldVpnService::class.java).setAction(AdShieldVpnService.ACTION_STOP))
                refreshStatus()
            }
        }
        val note = TextView(this).apply {
            text = "DNS filtering blocks known third-party ad domains. It cannot reliably remove ads embedded in a platform's own video stream. This test build supports IPv4 UDP DNS only."
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(0, pad / 2, 0, 0)
        }
        page.addView(title)
        page.addView(status)
        page.addView(stats)
        page.addView(heading)
        page.addView(hint)
        page.addView(scroll)
        page.addView(start)
        page.addView(stop)
        page.addView(note)
        setContentView(page)
    }

    private fun loadApps() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.queryIntentActivities(intent, 0)
        }
        val saved = getSharedPreferences("adshield", MODE_PRIVATE)
            .getStringSet("selected_apps", null)
        val candidates = resolved.mapNotNull { ri ->
            val ai = ri.activityInfo?.applicationInfo ?: return@mapNotNull null
            val label = packageManager.getApplicationLabel(ai).toString()
            val lower = label.lowercase()
            val isTarget = listOf("pocket fm", "pocketfm", "reelshort", "free reels", "freereels",
                "flash tv", "halo reels").any { lower.contains(it) }
            val isBrowser = listOf("chrome", "firefox", "samsung internet", "brave",
                "opera", "edge", "duckduckgo", "kiwi browser").any { lower.contains(it) }
            if (isTarget || isBrowser) AppChoice(ai.packageName, label, isTarget || isBrowser) else null
        }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }

        choices.clear()
        choices.addAll(candidates)
        checks.clear()
        appList.removeAllViews()

        if (choices.isEmpty()) {
            appList.addView(TextView(this).apply {
                text = "No supported apps were detected. Install Pocket FM, ReelShort, FreeReels, Halo Reels Max, Flash TV Pro or a supported browser, then reopen AdShield."
                setTextColor(Color.WHITE)
                textSize = 14f
            })
            return
        }

        choices.forEach { choice ->
            val checked = saved?.contains(choice.packageName) ?: true
            val cb = CheckBox(this).apply {
                text = choice.label
                isChecked = checked
                setTextColor(Color.WHITE)
                textSize = 15f
                setPadding(0, 5, 0, 5)
            }
            checks[choice.packageName] = cb
            appList.addView(cb)
        }
    }

    private fun saveAndStart() {
        val selected = checks.filterValues { it.isChecked }.keys.toSet()
        if (selected.isEmpty()) {
            status.text = "Select at least one app first."
            return
        }
        getSharedPreferences("adshield", MODE_PRIVATE).edit()
            .putStringSet("selected_apps", selected).apply()
        val prepare = VpnService.prepare(this)
        if (prepare != null) startActivityForResult(prepare, requestVpn)
        else startVpn()
    }

    private fun startVpn() {
        startForegroundService(Intent(this, AdShieldVpnService::class.java).setAction(AdShieldVpnService.ACTION_START))
        status.postDelayed({ refreshStatus() }, 700)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestVpn && resultCode == RESULT_OK) startVpn()
    }

    override fun onResume() {
        super.onResume()
        if (::status.isInitialized) refreshStatus()
    }

    private fun refreshStatus() {
        val p = getSharedPreferences("adshield", MODE_PRIVATE)
        status.text = if (p.getBoolean("active", false)) "🟢 Protection is ON" else "⚪ Protection is OFF"
        stats.text = "Blocked DNS: ${p.getLong("blocked", 0)}    Allowed DNS: ${p.getLong("passed", 0)}"
    }
}
