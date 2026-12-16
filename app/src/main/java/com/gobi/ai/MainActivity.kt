package com.gobi.ai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private data class Msg(val role: String, val content: String)

    private lateinit var prefs: SharedPreferences
    private lateinit var scrollView: ScrollView
    private lateinit var messagesLayout: LinearLayout
    private lateinit var input: EditText
    private lateinit var statusText: TextView
    private lateinit var ttsSwitch: Switch

    private val history = mutableListOf<Msg>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var typingView: View? = null
    private var typingDots = 0
    private var sending = false

    private val typingRunnable = object : Runnable {
        override fun run() {
            val view = typingView as? TextView ?: return
            typingDots = (typingDots + 1) % 4
            view.text = "Gobi type chesthunnadu" + ".".repeat(typingDots)
            mainHandler.postDelayed(this, 420)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        tts = TextToSpeech(this, this)
        setContentView(buildUi())
        loadHistory()
        if (history.isEmpty()) {
            addBubble(
                Msg(
                    "assistant",
                    "Guruvu garu, nenu Gobi. Settings lo Groq API key paste cheyyandi, tarvata chat start cheyyachu. Voice kosam mic tap cheyyandi."
                ),
                save = false
            )
        } else {
            history.forEach { addBubble(it, save = false) }
        }
        updateStatus()
        scrollToBottom()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(typingRunnable)
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int, strokeColor: Int? = null): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    }

    private fun label(text: String, size: Float, color: Int, bold: Boolean = false): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }
    }

    private fun iconButton(text: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = rounded(Color.parseColor("#1E1E20"), 14, Color.parseColor("#333338"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                marginStart = dp(8)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F0F10"))
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(10))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBox.addView(label("GOBI AI", 22f, Color.WHITE, bold = true))
        statusText = label("", 12f, Color.parseColor("#9A9AA3"))
        titleBox.addView(statusText)
        header.addView(titleBox)
        header.addView(iconButton("⚙") { showSettings() })
        header.addView(iconButton("🗑") { confirmClearChat() })
        root.addView(header)

        val divider = View(this).apply {
            setBackgroundColor(Color.parseColor("#26262B"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            )
        }
        root.addView(divider)

        // Messages
        messagesLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        scrollView = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(messagesLayout)
        }
        root.addView(scrollView)

        // Composer
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundColor(Color.parseColor("#141416"))
        }

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(label("Voice reply", 13f, Color.parseColor("#C9C9D1")))
        ttsSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean(KEY_TTS, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(KEY_TTS, checked).apply()
                if (!checked) tts?.stop()
            }
        }
        toggleRow.addView(ttsSwitch)
        val memoryBtn = label("  Memory / Settings", 13f, Color.parseColor("#C6FF00"), bold = true)
        memoryBtn.setOnClickListener { showSettings() }
        toggleRow.addView(memoryBtn)
        composer.addView(toggleRow)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(8), 0, 0)
        }
        val micBtn = iconButton("🎤") { startVoiceInput() }
        micBtn.layoutParams = LinearLayout.LayoutParams(dp(50), dp(52))
        inputRow.addView(micBtn)

        input = EditText(this).apply {
            hint = "Gobi ni adagandi..."
            setHintTextColor(Color.parseColor("#777780"))
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Color.parseColor("#1E1E20"), 18, Color.parseColor("#333338"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendCurrent()
                    true
                } else {
                    false
                }
            }
        }
        inputRow.addView(input)

        val sendBtn = Button(this).apply {
            text = "Send"
            setTextColor(Color.BLACK)
            setTypeface(typeface, Typeface.BOLD)
            background = rounded(Color.parseColor("#C6FF00"), 18)
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(52))
            setOnClickListener { sendCurrent() }
        }
        inputRow.addView(sendBtn)
        composer.addView(inputRow)
        root.addView(composer)
        return root
    }

    private fun updateStatus() {
        val hasKey = prefs.getString(KEY_API, "").isNullOrBlank().not()
        statusText.text = if (hasKey) {
            "Groq brain ready • Telugu Roman"
        } else {
            "Settings lo Groq key paste cheyyandi"
        }
    }

    private fun addBubble(msg: Msg, save: Boolean): TextView {
        val isUser = msg.role == "user"
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isUser) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val who = label(
            if (isUser) "MEERU" else "GOBI",
            10f,
            if (isUser) Color.parseColor("#C6FF00") else Color.parseColor("#9A9AA3"),
            bold = true
        )
        who.setPadding(dp(6), 0, dp(6), dp(3))
        wrapper.addView(who)

        val bubble = TextView(this).apply {
            text = msg.content
            textSize = 16f
            setLineSpacing(0f, 1.15f)
            setTextColor(Color.WHITE)
            setTextIsSelectable(true)
            maxWidth = dp(320)
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = if (isUser) {
                rounded(Color.parseColor("#26330A"), 18, Color.parseColor("#435C10"))
            } else {
                rounded(Color.parseColor("#1E1E20"), 18, Color.parseColor("#2E2E34"))
            }
        }
        wrapper.addView(bubble)
        messagesLayout.addView(wrapper)
        if (save) {
            history.add(msg)
            saveHistory()
        }
        scrollToBottom()
        return bubble
    }

    private fun scrollToBottom() {
        mainHandler.post {
            scrollView.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun showTyping() {
        hideTyping()
        val bubble = addBubble(Msg("assistant", "Gobi type chesthunnadu"), save = false)
        typingView = bubble
        typingDots = 0
        mainHandler.post(typingRunnable)
    }

    private fun hideTyping() {
        mainHandler.removeCallbacks(typingRunnable)
        val view = typingView ?: return
        val wrapper = view.parent as? View
        if (wrapper != null) messagesLayout.removeView(wrapper)
        typingView = null
    }

    // ---------- Chat flow ----------

    private fun sendCurrent() {
        if (sending) return
        val text = input.text.toString().trim()
        if (text.isEmpty()) return
        input.setText("")
        sendMessage(text)
    }

    private fun sendMessage(text: String) {
        val apiKey = prefs.getString(KEY_API, "")?.trim().orEmpty()
        addBubble(Msg("user", text), save = true)
        maybeSaveMemoryFrom(text)

        if (apiKey.isEmpty()) {
            addBubble(
                Msg("assistant", "Guruvu garu, mundu Settings (⚙) lo mee Groq API key paste cheyyandi. Key phone lone save avuthundi, ekkadiki velladhu."),
                save = true
            )
            showSettings()
            return
        }

        sending = true
        showTyping()
        Thread {
            try {
                val reply = askGroq(apiKey)
                runOnUiThread {
                    hideTyping()
                    sending = false
                    addBubble(Msg("assistant", reply), save = true)
                    if (ttsSwitch.isChecked) speak(reply)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    hideTyping()
                    sending = false
                    addBubble(
                        Msg("assistant", "Error vachindi Guruvu garu: ${e.message ?: "network problem"}. Internet / API key check chesi malli try cheyyandi."),
                        save = true
                    )
                }
            }
        }.start()
    }

    private fun maybeSaveMemoryFrom(text: String) {
        val lower = text.lowercase(Locale.ROOT)
        val triggers = listOf("remember:", "gurthu pettuko:", "gurthu pettuko", "save cheyyi:")
        val trigger = triggers.firstOrNull { lower.startsWith(it) } ?: return
        val fact = text.substring(trigger.length).trim().trimStart(':', ' ')
        if (fact.isEmpty()) return
        val old = prefs.getString(KEY_MEMORY, "")?.trim().orEmpty()
        val updated = if (old.isEmpty()) "- $fact" else "$old\n- $fact"
        prefs.edit().putString(KEY_MEMORY, updated.takeLast(4000)).apply()
        Toast.makeText(this, "Memory lo save chesanu", Toast.LENGTH_SHORT).show()
    }

    // ---------- Groq API ----------

    private fun systemPrompt(): String {
        val memory = prefs.getString(KEY_MEMORY, "")?.trim().orEmpty()
        val memoryBlock = if (memory.isEmpty()) {
            "User gurinchi save chesina facts levu."
        } else {
            "User gurinchi save chesina facts/preferences:\n$memory"
        }
        return """
            Meeru Gobi, user personal AI assistant.
            User ni eppudu "Guruvu garu" ani, formal "meeru" tho address cheyyandi. "nuvvu" / "rey" vadhu.
            Default language: Telugu Roman letters lo, English technical words mix chesi. User Telugu script lo adigithe Telugu script lone reply ivvandi. User English lo adigithe English lo reply ivvandi.
            Style: blunt, direct, no fluff. Yes-man laga undakandi; thappu unte clear ga cheppandi. Kaani user ni insult / swear cheyyakandi, eppudu respectful ga undandi.
            Teliyakapothe teliyadhu ani cheppandi, facts invent cheyyakandi.
            Short question ki short answer, complex question ki step-by-step answer ivvandi.
            Meeru phone app lo unnaru; internet browsing, files, phone control meeku levu ani avasaram aithe honest ga cheppandi.
            $memoryBlock
        """.trimIndent()
    }

    private fun askGroq(apiKey: String): String {
        val models = listOf(PRIMARY_MODEL, FALLBACK_MODEL)
        var lastError: Exception? = null
        for ((index, model) in models.withIndex()) {
            try {
                return callGroq(apiKey, model)
            } catch (e: GroqHttpException) {
                lastError = e
                // Rate limit / server error: try fallback model once.
                if ((e.code == 429 || e.code >= 500) && index < models.lastIndex) continue
                throw e
            } catch (e: Exception) {
                lastError = e
                if (index < models.lastIndex) continue
                throw e
            }
        }
        throw lastError ?: RuntimeException("Unknown error")
    }

    private class GroqHttpException(val code: Int, message: String) : RuntimeException(message)

    private fun callGroq(apiKey: String, model: String): String {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt()))
        history.takeLast(20).forEach { msg ->
            messages.put(JSONObject().put("role", msg.role).put("content", msg.content))
        }
        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.7)
            .put("max_tokens", 1024)

        val conn = (URL(GROQ_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 30000
            readTimeout = 60000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val responseText = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }
            if (code !in 200..299) {
                val hint = when (code) {
                    401 -> "API key thappu. Settings lo correct Groq key paste cheyyandi."
                    429 -> "Free quota / rate limit ayipoyindi. Konchem wait chesi try cheyyandi."
                    else -> "Groq error $code"
                }
                throw GroqHttpException(code, hint)
            }
            val json = JSONObject(responseText)
            val choices = json.optJSONArray("choices")
                ?: throw RuntimeException("Groq nunchi reply raledhu")
            if (choices.length() == 0) throw RuntimeException("Groq nunchi reply raledhu")
            val content = choices.getJSONObject(0)
                .optJSONObject("message")
                ?.optString("content")
                ?.trim()
                .orEmpty()
            if (content.isEmpty()) throw RuntimeException("Empty reply vachindi")
            return content
        } finally {
            conn.disconnect()
        }
    }

    // ---------- Settings / memory ----------

    private fun showSettings() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        container.addView(label("Groq API key", 14f, Color.WHITE, bold = true))
        val keyInput = EditText(this).apply {
            hint = "gsk_..."
            setText(prefs.getString(KEY_API, ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        container.addView(keyInput)
        container.addView(
            label(
                "Key phone lone save avuthundi. Evariki pampadhu, code lo hardcode cheyyaledhu.",
                12f,
                Color.parseColor("#9A9AA3")
            )
        )

        val memoryTitle = label("Memory (user facts / preferences)", 14f, Color.WHITE, bold = true)
        memoryTitle.setPadding(0, dp(16), 0, 0)
        container.addView(memoryTitle)
        val memoryInput = EditText(this).apply {
            hint = "- Naa peru ...\n- Naaku ... istam"
            setText(prefs.getString(KEY_MEMORY, ""))
            minLines = 4
            gravity = Gravity.TOP
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        container.addView(memoryInput)
        container.addView(
            label(
                "Chat lo \"gurthu pettuko: ...\" ani cheppina kuda ikkada save avuthundi. Model: $PRIMARY_MODEL, quota aithe $FALLBACK_MODEL fallback.",
                12f,
                Color.parseColor("#9A9AA3")
            )
        )

        val scroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                prefs.edit()
                    .putString(KEY_API, keyInput.text.toString().trim())
                    .putString(KEY_MEMORY, memoryInput.text.toString().trim())
                    .apply()
                updateStatus()
                Toast.makeText(this, "Save ayindi Guruvu garu", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmClearChat() {
        AlertDialog.Builder(this)
            .setTitle("Chat clear cheyyala?")
            .setMessage("Chat history delete avuthundi. Memory / API key delete kaavu.")
            .setPositiveButton("Clear") { _, _ ->
                history.clear()
                saveHistory()
                messagesLayout.removeAllViews()
                addBubble(Msg("assistant", "Chat clear chesanu Guruvu garu. Kotha ga start cheddam."), save = false)
            }
            .setNegativeButton("Vadhu", null)
            .show()
    }

    // ---------- History persistence ----------

    private fun saveHistory() {
        val array = JSONArray()
        history.takeLast(100).forEach { msg ->
            array.put(JSONObject().put("role", msg.role).put("content", msg.content))
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    private fun loadHistory() {
        val raw = prefs.getString(KEY_HISTORY, "")?.trim().orEmpty()
        if (raw.isEmpty()) return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val role = obj.optString("role")
                val content = obj.optString("content")
                if ((role == "user" || role == "assistant") && content.isNotBlank()) {
                    history.add(Msg(role, content))
                }
            }
        } catch (e: Exception) {
            history.clear()
        }
    }

    // ---------- Voice input / TTS ----------

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val teResult = tts?.setLanguage(Locale("te", "IN"))
            if (teResult == TextToSpeech.LANG_MISSING_DATA || teResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts?.language = Locale("en", "IN")
            }
            tts?.setSpeechRate(1.05f)
            tts?.setPitch(0.85f)
            ttsReady = true
        }
    }

    private fun speak(text: String) {
        if (!ttsReady) return
        val clean = text
            .replace(Regex("[*#`_>]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1200)
        if (clean.isEmpty()) return
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "gobi-reply")
    }

    private fun startVoiceInput() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "Ee phone lo voice recognition ledhu Guruvu garu", Toast.LENGTH_LONG).show()
            return
        }
        tts?.stop()
        speechRecognizer?.destroy()
        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        speechRecognizer = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                Toast.makeText(this@MainActivity, "Cheppandi Guruvu garu, vintunnanu...", Toast.LENGTH_SHORT).show()
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onError(error: Int) {
                Toast.makeText(
                    this@MainActivity,
                    "Voice ardham kaaledhu, malli try cheyyandi",
                    Toast.LENGTH_SHORT
                ).show()
            }
            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = matches?.firstOrNull()?.trim().orEmpty()
                if (spoken.isNotEmpty()) {
                    input.setText(spoken)
                    sendCurrent()
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "te-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "te-IN")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Cheppandi Guruvu garu")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        recognizer.startListening(intent)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startVoiceInput()
            } else {
                Toast.makeText(this, "Mic permission ivvakapothe voice pani cheyyadhu Guruvu garu", Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        private const val PREFS = "gobi_ai_prefs"
        private const val KEY_API = "groq_api_key"
        private const val KEY_MEMORY = "user_memory"
        private const val KEY_HISTORY = "chat_history"
        private const val KEY_TTS = "tts_enabled"
        private const val REQ_MIC = 1001
        private const val GROQ_URL = "https://api.groq.com/openai/v1/chat/completions"
        private const val PRIMARY_MODEL = "openai/gpt-oss-20b"
        private const val FALLBACK_MODEL = "llama-3.3-70b-versatile"
    }
}
