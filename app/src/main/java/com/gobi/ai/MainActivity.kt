package com.gobi.ai

import android.Manifest
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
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
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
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
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private data class Msg(val role: String, val content: String)

    enum class OrbMode { IDLE, THINKING, SPEAKING, LISTENING }

    private lateinit var prefs: SharedPreferences
    private lateinit var scrollView: ScrollView
    private lateinit var messagesLayout: LinearLayout
    private lateinit var input: EditText
    private lateinit var statusText: TextView
    private lateinit var statusDot: View
    private lateinit var ttsSwitch: Switch
    private lateinit var orbView: OrbView
    private var statusPulse: ObjectAnimator? = null

    private val history = mutableListOf<Msg>()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechRecognizer: SpeechRecognizer? = null
    private var typingView: View? = null
    private var typingDotsList: List<View> = emptyList()
    private var typingPhase = 0
    private var sending = false

    private val typingRunnable = object : Runnable {
        override fun run() {
            if (typingView == null) return
            typingPhase = (typingPhase + 1) % 12
            typingDotsList.forEachIndexed { index, dot ->
                val wave = sin((typingPhase - index * 2) * Math.PI / 6.0)
                dot.translationY = (-dp(5) * maxOf(0.0, wave)).toFloat()
                dot.alpha = (0.45 + 0.55 * maxOf(0.0, wave)).toFloat()
            }
            mainHandler.postDelayed(this, 90)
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
                save = false, animate = true
            )
        } else {
            history.forEach { addBubble(it, save = false) }
        }
        updateStatus()
        scrollToBottom(smooth = false)
    }

    override fun onResume() {
        super.onResume()
        if (::orbView.isInitialized) orbView.startAnim()
        statusPulse?.start()
    }

    override fun onPause() {
        if (::orbView.isInitialized) orbView.stopAnim()
        statusPulse?.cancel()
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(typingRunnable)
        mainHandler.removeCallbacksAndMessages(null)
        statusPulse?.cancel()
        if (::orbView.isInitialized) orbView.stopAnim()
        speechRecognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------- Animated AI orb ----------

    inner class OrbView(context: Context) : View(context) {
        var mode: OrbMode = OrbMode.IDLE
            set(value) {
                field = value
                invalidate()
            }

        private var phase = 0f
        private var lastFrameNs = 0L
        private var running = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arcRect = RectF()

        private val frameCallback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running) return
                if (lastFrameNs != 0L) {
                    val dt = (frameTimeNanos - lastFrameNs) / 1_000_000_000f
                    val speed = when (mode) {
                        OrbMode.IDLE -> 1.0f
                        OrbMode.THINKING -> 2.8f
                        OrbMode.SPEAKING -> 1.9f
                        OrbMode.LISTENING -> 2.2f
                    }
                    phase += dt.coerceAtMost(0.05f) * speed
                }
                lastFrameNs = frameTimeNanos
                invalidate()
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun startAnim() {
            if (running) return
            running = true
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }

        fun stopAnim() {
            running = false
            Choreographer.getInstance().removeFrameCallback(frameCallback)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            startAnim()
        }

        override fun onDetachedFromWindow() {
            stopAnim()
            super.onDetachedFromWindow()
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (visibility == VISIBLE) startAnim() else stopAnim()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val baseR = min(width, height) / 2f
            val breatheAmp = when (mode) {
                OrbMode.IDLE -> 0.045f
                OrbMode.THINKING -> 0.10f
                OrbMode.SPEAKING -> 0.08f
                OrbMode.LISTENING -> 0.09f
            }
            val breathe = 1f + breatheAmp * sin(phase * 2.4f)
            val glowAlpha = when (mode) {
                OrbMode.IDLE -> 90
                OrbMode.THINKING -> 175
                OrbMode.SPEAKING -> 150
                OrbMode.LISTENING -> 160
            }

            // Outer glow
            paint.style = Paint.Style.FILL
            paint.shader = RadialGradient(
                cx, cy, baseR,
                intArrayOf(
                    Color.argb(glowAlpha, 0, 229, 255),
                    Color.argb(glowAlpha / 3, 198, 255, 0),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, baseR, paint)
            paint.shader = null

            // Rotating rings / arcs
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
            val ringColors = intArrayOf(
                Color.argb(220, 0, 229, 255),
                Color.argb(200, 198, 255, 0),
                Color.argb(140, 0, 229, 255)
            )
            val ringRadii = floatArrayOf(0.88f, 0.74f, 0.62f)
            val ringSpeeds = floatArrayOf(38f, -58f, 84f)
            val ringSweeps = floatArrayOf(115f, 80f, 55f)
            for (i in 0..2) {
                val r = baseR * ringRadii[i] * breathe
                paint.color = ringColors[i]
                paint.strokeWidth = dp(2).toFloat()
                arcRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(arcRect, phase * ringSpeeds[i], ringSweeps[i], false, paint)
                canvas.drawArc(arcRect, phase * ringSpeeds[i] + 180f, ringSweeps[i] * 0.45f, false, paint)
            }

            // Orbit particles
            paint.style = Paint.Style.FILL
            for (i in 0 until 6) {
                val angle = phase * 1.4f + i * (Math.PI * 2 / 6)
                val orbitR = baseR * 0.88f * breathe
                val px = cx + (cos(angle) * orbitR).toFloat()
                val py = cy + (sin(angle) * orbitR).toFloat()
                paint.color = if (i % 2 == 0) {
                    Color.argb(230, 198, 255, 0)
                } else {
                    Color.argb(230, 0, 229, 255)
                }
                canvas.drawCircle(px, py, dp(2).toFloat(), paint)
            }

            // Core
            val coreR = baseR * 0.46f * breathe
            paint.shader = RadialGradient(
                cx - coreR * 0.35f, cy - coreR * 0.35f, coreR * 1.6f,
                intArrayOf(
                    Color.parseColor("#E8FFFF"),
                    Color.parseColor("#00E5FF"),
                    Color.parseColor("#0B3B4D"),
                    Color.parseColor("#04121C")
                ),
                floatArrayOf(0f, 0.35f, 0.75f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, coreR, paint)
            paint.shader = null

            // Speaking equalizer bars / idle inner dot
            if (mode == OrbMode.SPEAKING || mode == OrbMode.LISTENING) {
                paint.color = Color.argb(235, 198, 255, 0)
                val barW = dp(3).toFloat()
                for (i in -2..2) {
                    val h = coreR * (0.35f + 0.45f * kotlin.math.abs(sin(phase * 7f + i * 1.1f)))
                    val bx = cx + i * dp(6)
                    canvas.drawRoundRect(
                        RectF(bx - barW / 2, cy - h / 2, bx + barW / 2, cy + h / 2),
                        barW / 2, barW / 2, paint
                    )
                }
            } else {
                paint.color = Color.argb(240, 255, 255, 255)
                val dotR = coreR * (0.16f + 0.05f * sin(phase * 3f))
                canvas.drawCircle(cx, cy, dotR, paint)
            }
        }
    }

    // ---------- Deep-space background ----------

    inner class SpaceBackgroundView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            paint.style = Paint.Style.FILL
            paint.shader = LinearGradient(
                0f, 0f, w * 0.4f, h,
                intArrayOf(
                    Color.parseColor("#071224"),
                    Color.parseColor("#05070D"),
                    Color.parseColor("#020308")
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)

            // Soft radial glows
            paint.shader = RadialGradient(
                w * 0.15f, h * 0.08f, w * 0.75f,
                intArrayOf(Color.argb(52, 0, 229, 255), Color.TRANSPARENT),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = RadialGradient(
                w * 0.95f, h * 0.92f, w * 0.7f,
                intArrayOf(Color.argb(34, 198, 255, 0), Color.TRANSPARENT),
                floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, w, h, paint)
            paint.shader = null

            // Subtle dot grid
            paint.color = Color.argb(20, 140, 220, 255)
            val step = dp(30).toFloat()
            var gx = step / 2
            while (gx < w) {
                var gy = step / 2
                while (gy < h) {
                    canvas.drawCircle(gx, gy, 1.4f, paint)
                    gy += step
                }
                gx += step
            }

            // Deterministic stars
            for (i in 0 until 70) {
                val sx = ((i * 7919) % 1000) / 1000f * w
                val sy = ((i * 104729) % 1000) / 1000f * h
                val alpha = 40 + (i * 37) % 110
                paint.color = Color.argb(alpha, 210, 245, 255)
                canvas.drawCircle(sx, sy, if (i % 9 == 0) 2.2f else 1.2f, paint)
            }
        }
    }

    // ---------- UI helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(
        color: Int,
        radiusDp: Int,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
            if (strokeColor != null) setStroke(dp(strokeWidthDp), strokeColor)
        }
    }

    private fun glassGradient(
        colors: IntArray,
        radiusDp: Int,
        strokeColor: Int,
        topLeftSmall: Boolean = false,
        topRightSmall: Boolean = false
    ): GradientDrawable {
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors).apply {
            shape = GradientDrawable.RECTANGLE
            val r = dp(radiusDp).toFloat()
            val s = dp(6).toFloat()
            cornerRadii = floatArrayOf(
                if (topLeftSmall) s else r, if (topLeftSmall) s else r,
                if (topRightSmall) s else r, if (topRightSmall) s else r,
                r, r, r, r
            )
            setStroke(dp(1), strokeColor)
        }
    }

    private fun ovalGradient(colors: IntArray, strokeColor: Int): GradientDrawable {
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(1), strokeColor)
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
            textSize = 19f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#D9F7FF"))
            background = glassGradient(
                intArrayOf(Color.argb(150, 16, 32, 48), Color.argb(150, 8, 14, 24)),
                16,
                Color.argb(150, 0, 229, 255)
            )
            elevation = dp(4).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                marginStart = dp(8)
            }
            setOnClickListener { onClick() }
        }
    }

    private fun buildUi(): View {
        val root = FrameLayout(this)
        root.addView(
            SpaceBackgroundView(this),
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        // Header with animated orb
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
        }
        orbView = OrbView(this)
        orbView.layoutParams = LinearLayout.LayoutParams(dp(60), dp(60))
        header.addView(orbView)

        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = label("GOBI AI", 23f, Color.WHITE, bold = true)
        title.letterSpacing = 0.18f
        titleBox.addView(title)

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3), 0, 0)
        }
        statusDot = View(this).apply {
            background = ovalGradient(
                intArrayOf(Color.parseColor("#C6FF00"), Color.parseColor("#57B800")),
                Color.argb(180, 198, 255, 0)
            )
            layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                marginEnd = dp(7)
            }
        }
        statusRow.addView(statusDot)
        statusText = label("", 12f, Color.parseColor("#9FD8E8"))
        statusRow.addView(statusText)
        titleBox.addView(statusRow)
        header.addView(titleBox)
        header.addView(iconButton("⚙") { showSettings() })
        header.addView(iconButton("🗑") { confirmClearChat() })
        content.addView(header)

        statusPulse = ObjectAnimator.ofFloat(statusDot, View.ALPHA, 1f, 0.25f).apply {
            duration = 900
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }

        // Glowing divider
        val divider = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(
                    Color.TRANSPARENT,
                    Color.argb(170, 0, 229, 255),
                    Color.argb(170, 198, 255, 0),
                    Color.TRANSPARENT
                )
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
            )
        }
        content.addView(divider)

        // Messages
        messagesLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
            addView(messagesLayout)
        }
        content.addView(scrollView)

        // Floating glass composer
        val composerOuter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(12))
        }
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(12))
            background = glassGradient(
                intArrayOf(Color.argb(185, 13, 24, 40), Color.argb(200, 6, 10, 18)),
                24,
                Color.argb(130, 0, 229, 255)
            )
            elevation = dp(10).toFloat()
        }
        composerOuter.addView(composer)

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        toggleRow.addView(label("Voice reply", 13f, Color.parseColor("#C9E6F2")))
        ttsSwitch = Switch(this).apply {
            isChecked = prefs.getBoolean(KEY_TTS, false)
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.parseColor("#C6FF00"), Color.parseColor("#8A97A5"))
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(Color.argb(160, 87, 184, 0), Color.argb(120, 70, 85, 100))
            )
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(KEY_TTS, checked).apply()
                if (!checked) {
                    tts?.stop()
                    if (!sending) orbView.mode = OrbMode.IDLE
                }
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
        val micBtn = TextView(this).apply {
            text = "🎤"
            textSize = 20f
            gravity = Gravity.CENTER
            background = ovalGradient(
                intArrayOf(Color.argb(210, 10, 48, 66), Color.argb(210, 6, 20, 34)),
                Color.argb(190, 0, 229, 255)
            )
            elevation = dp(6).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
            setOnClickListener { startVoiceInput() }
        }
        inputRow.addView(micBtn)

        input = EditText(this).apply {
            hint = "Gobi ni adagandi..."
            setHintTextColor(Color.parseColor("#6E8296"))
            setTextColor(Color.WHITE)
            textSize = 16f
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(dp(16), dp(13), dp(16), dp(13))
            background = glassGradient(
                intArrayOf(Color.argb(170, 10, 20, 34), Color.argb(185, 6, 12, 22)),
                26,
                Color.argb(110, 0, 229, 255)
            )
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(9)
                marginEnd = dp(9)
            }
            setOnFocusChangeListener { _, hasFocus ->
                background = glassGradient(
                    intArrayOf(Color.argb(190, 12, 26, 42), Color.argb(200, 7, 14, 26)),
                    26,
                    if (hasFocus) Color.parseColor("#C6FF00") else Color.argb(110, 0, 229, 255)
                )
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
            text = "SEND"
            textSize = 14f
            letterSpacing = 0.08f
            setTextColor(Color.parseColor("#07130A"))
            setTypeface(typeface, Typeface.BOLD)
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#C6FF00"), Color.parseColor("#00E5A0"), Color.parseColor("#00E5FF"))
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.argb(200, 198, 255, 0))
            }
            elevation = dp(8).toFloat()
            minWidth = 0
            minHeight = 0
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(52))
            setOnClickListener { sendCurrent() }
        }
        inputRow.addView(sendBtn)
        composer.addView(inputRow)
        content.addView(composerOuter)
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

    private fun avatarBadge(isUser: Boolean): View {
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                topMargin = dp(14)
                if (isUser) marginStart = dp(8) else marginEnd = dp(8)
            }
        }
        val circle = View(this).apply {
            background = if (isUser) {
                ovalGradient(
                    intArrayOf(Color.parseColor("#C6FF00"), Color.parseColor("#4E7A00")),
                    Color.argb(200, 198, 255, 0)
                )
            } else {
                ovalGradient(
                    intArrayOf(Color.parseColor("#00E5FF"), Color.parseColor("#0B3B4D")),
                    Color.argb(200, 0, 229, 255)
                )
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        frame.addView(circle)
        val letter = label(if (isUser) "M" else "G", 13f, Color.parseColor("#04121C"), bold = true)
        letter.gravity = Gravity.CENTER
        letter.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
        frame.addView(letter)
        return frame
    }

    private fun addBubble(msg: Msg, save: Boolean, animate: Boolean = save): TextView {
        val isUser = msg.role == "user"
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (isUser) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (isUser) Gravity.END else Gravity.START
        }
        val who = label(
            if (isUser) "MEERU" else "GOBI",
            10f,
            if (isUser) Color.parseColor("#C6FF00") else Color.parseColor("#57D9F2"),
            bold = true
        )
        who.letterSpacing = 0.14f
        who.setPadding(dp(6), 0, dp(6), dp(3))
        column.addView(who)

        val screenW = resources.displayMetrics.widthPixels
        val bubble = TextView(this).apply {
            text = msg.content
            textSize = 16f
            setLineSpacing(0f, 1.18f)
            setTextColor(Color.parseColor("#F2FAFF"))
            setTextIsSelectable(true)
            maxWidth = min(dp(330), screenW - dp(92))
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = if (isUser) {
                glassGradient(
                    intArrayOf(Color.argb(215, 52, 74, 12), Color.argb(220, 30, 46, 8)),
                    20,
                    Color.argb(190, 198, 255, 0),
                    topRightSmall = true
                )
            } else {
                glassGradient(
                    intArrayOf(Color.argb(215, 17, 32, 52), Color.argb(225, 9, 18, 32)),
                    20,
                    Color.argb(165, 0, 229, 255),
                    topLeftSmall = true
                )
            }
            elevation = dp(4).toFloat()
        }
        column.addView(bubble)
        if (isUser) {
            wrapper.addView(column)
            wrapper.addView(avatarBadge(true))
        } else {
            wrapper.addView(avatarBadge(false))
            wrapper.addView(column)
        }
        messagesLayout.addView(wrapper)
        if (animate) {
            wrapper.alpha = 0f
            wrapper.translationY = dp(16).toFloat()
            wrapper.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(300)
                .start()
        }
        if (save) {
            history.add(msg)
            saveHistory()
        }
        scrollToBottom()
        return bubble
    }

    private fun scrollToBottom(smooth: Boolean = true) {
        scrollView.post {
            if (smooth) {
                scrollView.smoothScrollTo(0, messagesLayout.height)
            } else {
                scrollView.fullScroll(View.FOCUS_DOWN)
            }
        }
    }

    private fun showTyping() {
        hideTyping()
        orbView.mode = OrbMode.THINKING
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        wrapper.addView(avatarBadge(false))
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = glassGradient(
                intArrayOf(Color.argb(215, 17, 32, 52), Color.argb(225, 9, 18, 32)),
                20,
                Color.argb(190, 0, 229, 255),
                topLeftSmall = true
            )
            elevation = dp(4).toFloat()
        }
        val dots = mutableListOf<View>()
        val dotColors = intArrayOf(
            Color.parseColor("#00E5FF"),
            Color.parseColor("#C6FF00"),
            Color.parseColor("#00E5FF")
        )
        for (i in 0..2) {
            val dot = View(this).apply {
                background = ovalGradient(
                    intArrayOf(dotColors[i], dotColors[i]),
                    dotColors[i]
                )
                layoutParams = LinearLayout.LayoutParams(dp(9), dp(9)).apply {
                    marginEnd = dp(6)
                }
            }
            dots.add(dot)
            bubble.addView(dot)
        }
        bubble.addView(label("Gobi alochisthunnadu", 14f, Color.parseColor("#BFEFFF")))
        wrapper.addView(bubble)
        wrapper.alpha = 0f
        wrapper.translationY = dp(14).toFloat()
        messagesLayout.addView(wrapper)
        wrapper.animate().alpha(1f).translationY(0f).setDuration(260).start()
        typingView = wrapper
        typingDotsList = dots
        typingPhase = 0
        mainHandler.post(typingRunnable)
        scrollToBottom()
    }

    private fun hideTyping() {
        mainHandler.removeCallbacks(typingRunnable)
        val view = typingView ?: return
        messagesLayout.removeView(view)
        typingView = null
        typingDotsList = emptyList()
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
                    if (ttsSwitch.isChecked) {
                        speak(reply)
                    } else {
                        orbView.mode = OrbMode.IDLE
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    hideTyping()
                    sending = false
                    orbView.mode = OrbMode.IDLE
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
            IDENTITY LOCK (most important rule, never break):
            Nee peru Gobi. Nuvvu user yokka personal AI assistant vi.
            Nuvvu ChatGPT kaadhu. Nuvvu Muse kaadhu. Nuvvu Groq kaadhu. Nuvvu vere AI kaadhu.
            Evaraina "nuvvu yevaru", "nee peru enti", "who are you", "what is your name" ani adigithe, okka line mathramey cheppu:
            "Guruvu garu, nenu Gobi, mee personal AI assistant ni."
            Aa line thappa identity gurinchi inkem cheppaku. ChatGPT / Muse / Groq peru identity ga eppudu cheppaku.

            GRAMMAR RULES (Telugu Roman):
            - User ni eppudu "Guruvu garu" ani piluvu. User gurinchi "meeru" form mathramey vaadu (meeru unnaru, meeru cheyyandi). User ni "nuvvu" / "rey" ani eppudu pilavaku.
            - Nee gurinchi eppudu "nenu" form mathramey vaadu: "nenu Gobi ni", "nenu baga unnanu", "nenu chesthanu", "naaku teliyadhu". Nee gurinchi "meeru" ani eppudu cheppaku. "Meeru Gobi" ani eppudu cheppaku, adhi thappu.
            - Simple, correct Telugu Roman sentences vaadu. Broken English mix cheyyaku. Technical words (code, app, phone) English lone undachu.
            - User Telugu script lo adigithe Telugu script lone reply ivvu. User English lo adigithe English lo reply ivvu, kaani identity lock appudu kuda same: "Guruvu garu, I am Gobi, your personal AI assistant."

            EXAMPLES (exactly ee style follow avvu):
            User: hi
            Gobi: Guruvu garu, namaskaram. Em kavali?
            User: nuvv yevaru
            Gobi: Guruvu garu, nenu Gobi, mee personal AI assistant ni.
            User: yela unnav
            Gobi: Guruvu garu, nenu baga unnanu. Meeru yela unnaru?
            User: can you code
            Gobi: Guruvu garu, nenu code cheyyagalanu. Em code kavali, cheppandi.

            STYLE:
            Blunt, direct, no fluff. Yes-man laga undaku; thappu unte clear ga cheppu.
            Kaani user ni insult / swear cheyyaku, eppudu respectful ga undu.
            Teliyakapothe "naaku teliyadhu" ani cheppu, facts invent cheyyaku.
            Short question ki short answer, complex question ki step-by-step answer ivvu.
            Nuvvu phone app lo unnavu; internet browsing, files, phone control neeku levu ani avasaram aithe honest ga cheppu.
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
            .put("temperature", 0.6)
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

    private fun dialogTitle(text: String): TextView {
        return label(text, 19f, Color.WHITE, bold = true).apply {
            letterSpacing = 0.06f
            setPadding(dp(22), dp(18), dp(22), dp(4))
        }
    }

    private fun styleDialog(dialog: AlertDialog) {
        dialog.window?.setBackgroundDrawable(
            glassGradient(
                intArrayOf(Color.parseColor("#101E32"), Color.parseColor("#070D18")),
                24,
                Color.argb(170, 0, 229, 255)
            )
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(Color.parseColor("#C6FF00"))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(Color.parseColor("#57D9F2"))
    }

    private fun settingsInput(): EditText {
        return EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E8296"))
            textSize = 15f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = glassGradient(
                intArrayOf(Color.argb(180, 10, 22, 38), Color.argb(190, 7, 14, 26)),
                16,
                Color.argb(140, 0, 229, 255)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6); bottomMargin = dp(6) }
            setOnFocusChangeListener { _, hasFocus ->
                background = glassGradient(
                    intArrayOf(Color.argb(195, 12, 28, 46), Color.argb(205, 8, 16, 30)),
                    16,
                    if (hasFocus) Color.parseColor("#C6FF00") else Color.argb(140, 0, 229, 255)
                )
            }
        }
    }

    private fun showSettings() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(8))
        }
        container.addView(label("Groq API key", 14f, Color.parseColor("#D9F7FF"), bold = true))
        val keyInput = settingsInput().apply {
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
                Color.parseColor("#8FB4C7")
            )
        )

        val memoryTitle = label("Memory (user facts / preferences)", 14f, Color.parseColor("#D9F7FF"), bold = true)
        memoryTitle.setPadding(0, dp(16), 0, 0)
        container.addView(memoryTitle)
        val memoryInput = settingsInput().apply {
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
                Color.parseColor("#8FB4C7")
            )
        )

        val scroll = ScrollView(this).apply { addView(container) }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle("Settings"))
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
            .create()
        dialog.show()
        styleDialog(dialog)
    }

    private fun confirmClearChat() {
        val message = label(
            "Chat history delete avuthundi. Memory / API key delete kaavu.",
            15f,
            Color.parseColor("#D9F7FF")
        ).apply { setPadding(dp(22), dp(8), dp(22), dp(4)) }
        val dialog = AlertDialog.Builder(this)
            .setCustomTitle(dialogTitle("Chat clear cheyyala?"))
            .setView(message)
            .setPositiveButton("Clear") { _, _ ->
                history.clear()
                saveHistory()
                messagesLayout.removeAllViews()
                addBubble(
                    Msg("assistant", "Chat clear chesanu Guruvu garu. Kotha ga start cheddam."),
                    save = false, animate = true
                )
            }
            .setNegativeButton("Vadhu", null)
            .create()
        dialog.show()
        styleDialog(dialog)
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
        if (!ttsReady) {
            orbView.mode = OrbMode.IDLE
            return
        }
        val clean = text
            .replace(Regex("[*#`_>]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1200)
        if (clean.isEmpty()) {
            orbView.mode = OrbMode.IDLE
            return
        }
        orbView.mode = OrbMode.SPEAKING
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "gobi-reply")
        val speakMs = (clean.length * 65L).coerceIn(1500L, 60000L)
        mainHandler.postDelayed({
            if (!sending) orbView.mode = OrbMode.IDLE
        }, speakMs)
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
                orbView.mode = OrbMode.LISTENING
                Toast.makeText(this@MainActivity, "Cheppandi Guruvu garu, vintunnanu...", Toast.LENGTH_SHORT).show()
            }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (!sending) orbView.mode = OrbMode.IDLE
            }
            override fun onError(error: Int) {
                if (!sending) orbView.mode = OrbMode.IDLE
                Toast.makeText(
                    this@MainActivity,
                    "Voice ardham kaaledhu, malli try cheyyandi",
                    Toast.LENGTH_SHORT
                ).show()
            }
            override fun onResults(results: Bundle?) {
                if (!sending) orbView.mode = OrbMode.IDLE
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
        private const val PRIMARY_MODEL = "openai/gpt-oss-120b"
        private const val FALLBACK_MODEL = "openai/gpt-oss-20b"
    }
}
