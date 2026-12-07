package com.smartai.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var statusText: TextView
    private lateinit var accStatusText: TextView
    private lateinit var startStopBtn: Button
    private lateinit var quickToggleBtn: Button
    private lateinit var tabSmartAiBtn: Button
    private lateinit var tabAssistantBtn: Button
    private lateinit var smartaiWebView: WebView
    private lateinit var assistantPanel: ScrollView

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshUI()
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.serverUrlInput)
        statusText = findViewById(R.id.serviceStatusText)
        accStatusText = findViewById(R.id.accessibilityStatusText)
        startStopBtn = findViewById(R.id.startStopBtn)
        quickToggleBtn = findViewById(R.id.quickToggleAssistantBtn)
        tabSmartAiBtn = findViewById(R.id.tabSmartAiBtn)
        tabAssistantBtn = findViewById(R.id.tabAssistantBtn)
        smartaiWebView = findViewById(R.id.smartaiWebView)
        assistantPanel = findViewById(R.id.assistantPanel)

        val prefs = getSharedPreferences(VoiceAssistantService.PREFS_NAME, Context.MODE_PRIVATE)
        val resolvedUrl = VoiceAssistantService.resolveServerUrl(
            prefs.getString(VoiceAssistantService.KEY_SERVER_URL, VoiceAssistantService.DEFAULT_SERVER_URL)
        )
        prefs.edit().putString(VoiceAssistantService.KEY_SERVER_URL, resolvedUrl).apply()
        urlInput.setText(resolvedUrl)

        setupWebView(resolvedUrl)

        tabSmartAiBtn.setOnClickListener { showTab(showWeb = true) }
        tabAssistantBtn.setOnClickListener { showTab(showWeb = false) }
        quickToggleBtn.setOnClickListener { toggleVoiceAssistant() }
        startStopBtn.setOnClickListener { toggleVoiceAssistant() }

        findViewById<Button>(R.id.saveUrlBtn).setOnClickListener {
            val raw = urlInput.text.toString().trim()
            if (raw.isNotEmpty()) {
                val url = VoiceAssistantService.resolveServerUrl(raw)
                prefs.edit().putString(VoiceAssistantService.KEY_SERVER_URL, url).apply()
                urlInput.setText(url)
                smartaiWebView.loadUrl(url)
                Toast.makeText(this, "Server URL Saved & Reloaded!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.grantPermissionsBtn).setOnClickListener {
            requestRequiredPermissions()
        }

        findViewById<Button>(R.id.openAccessibilityBtn).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Installed Apps -> SmartAI Phone Control ON karein", Toast.LENGTH_LONG).show()
        }

        findViewById<Button>(R.id.openPopupPermBtn).setOnClickListener {
            openBackgroundPopupSettings()
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (smartaiWebView.visibility == View.VISIBLE && smartaiWebView.canGoBack()) {
                    smartaiWebView.goBack()
                } else if (assistantPanel.visibility == View.VISIBLE) {
                    showTab(showWeb = true)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        // Show Assistant tab first if permissions or accessibility are not yet ready
        if (!hasMicPermission() || !SmartAIAccessibilityService.isEnabled()) {
            showTab(showWeb = false)
        } else {
            showTab(showWeb = true)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView(url: String) {
        smartaiWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        smartaiWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, urlStr: String?): Boolean {
                return false
            }
        }
        smartaiWebView.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest?) {
                runOnUiThread {
                    request?.grant(request.resources)
                }
            }
        }
        smartaiWebView.loadUrl(url)
    }

    private fun showTab(showWeb: Boolean) {
        smartaiWebView.visibility = if (showWeb) View.VISIBLE else View.GONE
        assistantPanel.visibility = if (showWeb) View.GONE else View.VISIBLE

        tabSmartAiBtn.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (showWeb) "#0284C7" else "#1E293B")
        )
        tabAssistantBtn.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (showWeb) "#1E293B" else "#0284C7")
        )
    }

    private fun toggleVoiceAssistant() {
        if (VoiceAssistantService.isRunning) {
            stopService(Intent(this, VoiceAssistantService::class.java))
            statusText.postDelayed({ refreshUI() }, 300)
        } else {
            if (!hasMicPermission()) {
                requestRequiredPermissions()
                Toast.makeText(this, "Pehle Microphone, Call aur Contacts permission allow karein!", Toast.LENGTH_SHORT).show()
                return
            }
            val svcIntent = Intent(this, VoiceAssistantService::class.java)
            ContextCompat.startForegroundService(this, svcIntent)
            statusText.postDelayed({ refreshUI() }, 350)
        }
    }

    private fun requestRequiredPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permLauncher.launch(perms.toTypedArray())
    }

    private fun openBackgroundPopupSettings() {
        try {
            val miuiIntent = Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
                putExtra("extra_pkgname", packageName)
            }
            startActivity(miuiIntent)
            Toast.makeText(this, "Other permissions -> Display pop-up windows while running in background ON karein", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
                }
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUI()
    }

    private fun hasMicPermission(): Boolean {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun refreshUI() {
        val accOn = SmartAIAccessibilityService.isEnabled()
        accStatusText.text = if (accOn) "✅ Phone Control (Accessibility): ON" else "❌ Phone Control (Accessibility): OFF"

        val micOn = hasMicPermission()
        val running = VoiceAssistantService.isRunning
        statusText.text = when {
            running -> "🎙️ Background Assistant: RUNNING"
            !micOn -> "⚠️ Microphone Permission Required"
            else -> "⏹ Background Assistant: STOPPED"
        }
        startStopBtn.text = if (running) "⏹ Stop Background Assistant" else "🎙️ Start Background Voice Assistant"
        quickToggleBtn.text = if (running) "⏹ Mic ON" else "▶ Mic"
        quickToggleBtn.backgroundTintList = ColorStateList.valueOf(
            Color.parseColor(if (running) "#DC2626" else "#16A34A")
        )
    }
}
