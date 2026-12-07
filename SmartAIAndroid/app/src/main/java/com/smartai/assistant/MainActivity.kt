package com.smartai.assistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: EditText
    private lateinit var statusText: TextView
    private lateinit var accStatusText: TextView
    private lateinit var startStopBtn: Button

    private val permLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshUI()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        urlInput = findViewById(R.id.serverUrlInput)
        statusText = findViewById(R.id.serviceStatusText)
        accStatusText = findViewById(R.id.accessibilityStatusText)
        startStopBtn = findViewById(R.id.startStopBtn)

        val prefs = getSharedPreferences(VoiceAssistantService.PREFS_NAME, Context.MODE_PRIVATE)
        urlInput.setText(prefs.getString(VoiceAssistantService.KEY_SERVER_URL, VoiceAssistantService.DEFAULT_SERVER_URL))

        findViewById<Button>(R.id.saveUrlBtn).setOnClickListener {
            val url = urlInput.text.toString().trim()
            if (url.isNotEmpty()) {
                prefs.edit().putString(VoiceAssistantService.KEY_SERVER_URL, url).apply()
                Toast.makeText(this, "Server URL Saved!", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.grantPermissionsBtn).setOnClickListener {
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

        findViewById<Button>(R.id.openAccessibilityBtn).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Installed Apps -> SmartAI Phone Control ON karein", Toast.LENGTH_LONG).show()
        }

        startStopBtn.setOnClickListener {
            if (VoiceAssistantService.isRunning) {
                stopService(Intent(this, VoiceAssistantService::class.java))
                statusText.postDelayed({ refreshUI() }, 300)
            } else {
                if (!hasMicPermission()) {
                    Toast.makeText(this, "Pehle Microphone permission allow karein!", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val svcIntent = Intent(this, VoiceAssistantService::class.java)
                ContextCompat.startForegroundService(this, svcIntent)
                statusText.postDelayed({ refreshUI() }, 350)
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
    }
}
