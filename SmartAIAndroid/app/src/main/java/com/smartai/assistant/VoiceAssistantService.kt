package com.smartai.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.ContactsContract
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class VoiceAssistantService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val CHANNEL_ID = "smartai_voice_channel"
        const val NOTIF_ID = 1001
        const val ACTION_STOP = "com.smartai.assistant.ACTION_STOP"
        const val PREFS_NAME = "smartai_prefs"
        const val KEY_SERVER_URL = "server_url"
        const val DEFAULT_SERVER_URL = "https://leadership-courses-bunch-huge.trycloudflare.com"

        @Volatile
        var isRunning: Boolean = false
            private set
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var audioManager: AudioManager? = null
    private var isBeepMuted = false
    private var isTtsReady = false
    private var isSpeaking = false
    private var isListening = false

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        audioManager = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification("SmartAI sun raha hai..."))
        tts = TextToSpeech(this, this)
        initSpeechRecognizer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        mainHandler.postDelayed({ startListening() }, 400)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        muteRecognizerBeep(false)
        mainHandler.removeCallbacksAndMessages(null)
        serviceScope.cancel()
        try { speechRecognizer?.destroy() } catch (_: Exception) {}
        try { tts?.stop(); tts?.shutdown() } catch (_: Exception) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val res = tts?.setLanguage(Locale("hi", "IN"))
            isTtsReady = res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED
            tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    isSpeaking = true
                }

                override fun onDone(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.postDelayed({ startListening() }, 350)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    isSpeaking = false
                    mainHandler.postDelayed({ startListening() }, 450)
                }
            })
            speak("SmartAI ready hai. Boliye kya kaam karna hai?")
        }
    }

    private fun initSpeechRecognizer() {
        mainHandler.post {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) {
                updateNotification("Speech recognition available nahi hai")
                return@post
            }
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isListening = true
                        mainHandler.postDelayed({ muteRecognizerBeep(false) }, 450)
                        updateNotification("🎙️ Sun raha hoon... Boliye!")
                    }
                    override fun onBeginningOfSpeech() {
                        muteRecognizerBeep(false)
                    }
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {
                        isListening = false
                        muteRecognizerBeep(true)
                        mainHandler.postDelayed({
                            if (!isSpeaking) muteRecognizerBeep(false)
                        }, 350)
                    }
                    override fun onError(error: Int) {
                        isListening = false
                        muteRecognizerBeep(false)
                        if (isRunning && !isSpeaking) {
                            mainHandler.postDelayed({ startListening() }, 400)
                        }
                    }
                    override fun onResults(results: Bundle?) {
                        isListening = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            handleVoiceCommand(spoken)
                        } else if (isRunning && !isSpeaking) {
                            mainHandler.postDelayed({ startListening() }, 400)
                        }
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
    }

    private fun muteRecognizerBeep(mute: Boolean) {
        val am = audioManager ?: return
        if (mute == isBeepMuted) return
        isBeepMuted = mute
        val dir = if (mute) AudioManager.ADJUST_MUTE else AudioManager.ADJUST_UNMUTE
        try { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, 0) } catch (_: Exception) {}
        try { am.adjustStreamVolume(AudioManager.STREAM_NOTIFICATION, dir, 0) } catch (_: Exception) {}
        try { am.adjustStreamVolume(AudioManager.STREAM_SYSTEM, dir, 0) } catch (_: Exception) {}
    }

    private fun startListening() {
        if (!isRunning || isSpeaking || isListening) return
        mainHandler.post {
            try {
                muteRecognizerBeep(true)
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "hi-IN")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 900L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 800L)
                }
                speechRecognizer?.startListening(intent)
            } catch (_: Exception) {
                muteRecognizerBeep(false)
                mainHandler.postDelayed({ startListening() }, 500)
            }
        }
    }

    private fun speak(text: String) {
        muteRecognizerBeep(false)
        val clean = text.trim()
        if (clean.isEmpty()) {
            mainHandler.postDelayed({ startListening() }, 300)
            return
        }
        updateNotification("🔊 $clean")
        if (isTtsReady && tts != null) {
            isSpeaking = true
            tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "smartai_${System.currentTimeMillis()}")
        } else {
            mainHandler.postDelayed({ startListening() }, 500)
        }
    }

    private fun handleVoiceCommand(command: String) {
        val lower = command.lowercase().trim()
        val acc = SmartAIAccessibilityService.instance

        // Fast local phone navigation commands
        if (lower == "stop" || lower.contains("band karo") || lower.contains("assistant roko")) {
            speak("Theek hai, SmartAI band kar raha hoon.")
            mainHandler.postDelayed({ stopSelf() }, 1800)
            return
        }

        if (acc != null) {
            val openMatch = Regex("""^(?:open|kholo|launch|start)\s+(.+)$""").find(lower)
                ?: Regex("""^(.+?)\s+(?:open\s*karo|open\s*kar\s*do|open\s*kijiye|kholo|khol\s*do|khol\s*de|chalu\s*karo|chalu\s*kar\s*do|open)$""").find(lower)
            if (openMatch != null) {
                val appName = openMatch.groupValues[1]
                    .replace(Regex("""\b(mere|phone|me|mein|par|app|ko|please|jara|zara)\b"""), " ")
                    .replace(Regex("""\s+"""), " ")
                    .trim()
                if (appName.isNotEmpty() && acc.openAppByName(appName)) {
                    speak("$appName open kar diya hai.")
                    return
                }
            }
            when {
                lower == "back" || lower.contains("peeche jao") || lower.contains("back jao") -> {
                    acc.goBack()
                    speak("Back kar diya.")
                    return
                }
                lower == "home" || lower.contains("home jao") || lower.contains("home screen") -> {
                    acc.goHome()
                    speak("Home screen par aa gaye.")
                    return
                }
                lower.contains("scroll down") || lower.contains("neeche scroll") -> {
                    acc.scrollScreen(down = true)
                    speak("Neeche scroll kar diya.")
                    return
                }
                lower.contains("scroll up") || lower.contains("upar scroll") -> {
                    acc.scrollScreen(down = false)
                    speak("Upar scroll kar diya.")
                    return
                }
                lower.startsWith("click ") -> {
                    val target = lower.removePrefix("click ").trim()
                    if (acc.clickByText(target)) {
                        speak("$target par click kar diya.")
                        return
                    }
                }
                lower.startsWith("type ") || lower.startsWith("likho ") -> {
                    val txt = command.substringAfter(" ").trim()
                    if (acc.typeIntoFocusedOrFirstInput(txt)) {
                        speak("Likh diya hai.")
                        return
                    }
                }
            }
        }

        // Voice Phone Call: "call rahul" / "rahul ko call karo" / "call 9876543210"
        val callMatch = Regex("""^(?:call|dial|phone\s*lagao)\s+(.+)$""").find(lower)
            ?: Regex("""^(.+?)\s+(?:ko\s*)?(?:call\s*karo|call\s*kar\s*do|call\s*lagao|phone\s*karo|phone\s*lagao)$""").find(lower)
        if (callMatch != null) {
            val target = callMatch.groupValues[1].trim()
            if (makePhoneCall(target)) {
                speak("$target ko call laga raha hoon.")
                return
            }
        }

        // Otherwise ask SmartAI Backend with current screen context
        askSmartAIBackend(command, acc?.getScreenSummary() ?: "Accessibility off")
    }

    private fun askSmartAIBackend(userCommand: String, screenSummary: String) {
        updateNotification("🤖 Soch raha hoon...")
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val baseUrl = (prefs.getString(KEY_SERVER_URL, DEFAULT_SERVER_URL) ?: DEFAULT_SERVER_URL).trimEnd('/')

        val prompt = """
You are SmartAI Android Phone Agent. User spoke: "$userCommand"
Current phone screen elements:
$screenSummary

If the user wants to control the phone, reply ONLY with a single JSON object:
{"action":"open_app|click|type|call|message|scroll_down|scroll_up|back|home|none","target":"app name, contact/number, button text, or text to type","message":"message text if action is message","reply":"short Hindi/Hinglish spoken confirmation"}
Otherwise reply normally in 1-2 short Hindi/Hinglish sentences.
        """.trimIndent()

        serviceScope.launch {
            try {
                val payload = JSONObject().apply {
                    put("message", prompt)
                    put("engine", "gemini")
                }
                val req = Request.Builder()
                    .url("$baseUrl/api/chat")
                    .post(payload.toString().toRequestBody("application/json".toMediaType()))
                    .build()

                httpClient.newCall(req).execute().use { resp ->
                    val bodyStr = resp.body?.string().orEmpty()
                    val json = JSONObject(bodyStr)
                    val reply = json.optString("reply", "Jawab nahi mila.")
                    executeAiActionIfAny(reply)
                }
            } catch (e: Exception) {
                speak("Server se connect nahi ho paya. Kripya SmartAI server URL check karein.")
            }
        }
    }

    private fun executeAiActionIfAny(rawReply: String) {
        val acc = SmartAIAccessibilityService.instance
        val trimmed = rawReply.trim()
        val jsonStart = trimmed.indexOf('{')
        val jsonEnd = trimmed.lastIndexOf('}')

        if (jsonStart >= 0 && jsonEnd > jsonStart) {
            try {
                val obj = JSONObject(trimmed.substring(jsonStart, jsonEnd + 1))
                val action = obj.optString("action", "none")
                val target = obj.optString("target", "")
                val msgBody = obj.optString("message", "")
                val spokenReply = obj.optString("reply", "Ho gaya.")

                when (action) {
                    "call" -> makePhoneCall(target)
                    "message" -> sendWhatsAppMessage(target, msgBody)
                }

                if (acc != null) {
                    when (action) {
                        "open_app" -> acc.openAppByName(target)
                        "click" -> acc.clickByText(target)
                        "type" -> acc.typeIntoFocusedOrFirstInput(target)
                        "scroll_down" -> acc.scrollScreen(down = true)
                        "scroll_up" -> acc.scrollScreen(down = false)
                        "back" -> acc.goBack()
                        "home" -> acc.goHome()
                    }
                }
                speak(spokenReply)
                return
            } catch (_: Exception) {
                // Fall through to normal spoken reply
            }
        }
        speak(trimmed.take(350))
    }

    private fun findPhoneNumberByName(nameQuery: String): String? {
        val digitsOnly = nameQuery.replace(Regex("""[^\d+]"""), "")
        if (digitsOnly.length >= 7) return digitsOnly

        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        val query = nameQuery.trim().lowercase()
        if (query.isEmpty()) return null

        val cursor = contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            null
        ) ?: return null

        cursor.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val cName = c.getString(nameIdx)?.lowercase().orEmpty()
                val cNum = c.getString(numIdx)?.replace(Regex("""[\s\-()]"""), "").orEmpty()
                if (cName.contains(query) && cNum.isNotEmpty()) {
                    return cNum
                }
            }
        }
        return null
    }

    private fun makePhoneCall(target: String): Boolean {
        val number = findPhoneNumberByName(target) ?: return false
        val hasCallPerm = ContextCompat.checkSelfPermission(this, android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        val intent = Intent(if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL).apply {
            data = Uri.parse("tel:$number")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        startActivity(intent)
        return true
    }

    private fun sendWhatsAppMessage(target: String, text: String): Boolean {
        val number = findPhoneNumberByName(target)?.replace(Regex("""[^\d]"""), "")
        val encoded = Uri.encode(text)
        return try {
            val intent = if (!number.isNullOrEmpty()) {
                val fullNum = if (number.length == 10) "91$number" else number
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$fullNum?text=$encoded"))
            } else {
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    setPackage("com.whatsapp")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "SmartAI Background Voice",
                NotificationManager.IMPORTANCE_LOW
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, VoiceAssistantService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("SmartAI Voice Assistant")
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(statusText: String) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, buildNotification(statusText))
    }
}
