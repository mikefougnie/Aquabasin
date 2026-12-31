package com.mikefougnie.aquabasin

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

private const val INK = 0xffeef6ff.toInt()
private const val MUTE = 0xff9fb4d8.toInt()
private const val PANEL = 0xbd0e1c3e.toInt()
private const val LINE = 0x33aac8ff
private const val GOLD = 0xffffe27a.toInt()
private const val AQUA = 0xff37d6e8.toInt()
private const val TEAL = 0xff1b7f95.toInt()

class MainActivity : Activity() {
    private lateinit var surface: GLSurfaceView
    private lateinit var renderer: GameRenderer
    private val sound = Sound()
    private var playing = false
    private var inGame = false
    private var lastTop = -1
    private var lastBottom = -1

    private lateinit var hud: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var bottom: LinearLayout
    private lateinit var scoreText: TextView
    private lateinit var levelText: TextView
    private lateinit var multiplierText: TextView
    private lateinit var nextText: TextView
    private lateinit var quakeLabel: TextView
    private lateinit var drainLabel: TextView
    private lateinit var quakeBar: Bar
    private lateinit var drainBar: Bar
    private lateinit var levelBar: Bar
    private lateinit var message: TextView
    private lateinit var nowText: TextView
    private lateinit var soundButton: Button
    private lateinit var stick: StickView
    private lateinit var dropButton: RoundButton

    private lateinit var overlay: ScrollView
    private lateinit var heading: TextView
    private lateinit var result: TextView
    private lateinit var howTo: TextView
    private lateinit var namer: LinearLayout
    private lateinit var nameField: EditText
    private lateinit var saveButton: Button
    private lateinit var scoreList: LinearLayout
    private lateinit var resumeButton: Button

    private val prefs by lazy { getSharedPreferences("aquabasin", Context.MODE_PRIVATE) }
    private var scores: List<Score> = emptyList()
    private var entry: Score? = null

    private val clearMessage = Runnable { message.text = "" }

    private val density get() = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private fun dp(v: Int) = dp(v.toFloat())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        renderer = GameRenderer(
            sound,
            onHud = { h -> runOnUiThread { showHud(h) } },
            onMessage = { m -> runOnUiThread { showMessage(m) } },
            onGameOver = { s, l -> runOnUiThread { gameOver(s, l) } }
        )
        surface = GLSurfaceView(this).apply {
            setEGLContextClientVersion(2)
            preserveEGLContextOnPause = true
            setEGLConfigChooser(SmoothConfig())
            setRenderer(renderer)
        }
        @SuppressLint("ClickableViewAccessibility")
        fun listen() = surface.setOnTouchListener { _, e ->
            val x = e.x
            val y = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> command { touch(x, y, true) }
                MotionEvent.ACTION_MOVE -> command { touch(x, y, false) }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> command { drop(false) }
            }
            true
        }
        listen()

        val root = FrameLayout(this)
        root.addView(surface)
        root.addView(buildHud())
        root.addView(buildOverlay())
        root.addView(RainView(this))
        setContentView(root)

        root.setOnApplyWindowInsetsListener { _, insets ->
            val (t, b) = if (Build.VERSION.SDK_INT >= 30) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                i.top to i.bottom
            } else {
                @Suppress("DEPRECATION")
                (insets.systemWindowInsetTop to insets.systemWindowInsetBottom)
            }
            hud.setPadding(dp(16), t + dp(8), dp(16), b + dp(8))
            overlay.setPadding(dp(16), t + dp(8), dp(16), b + dp(8))
            insets
        }
        hud.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val topSpace = top.bottom
            val bottomSpace = hud.height - bottom.top
            if (topSpace != lastTop || bottomSpace != lastBottom) {
                lastTop = topSpace
                lastBottom = bottomSpace
                command { setInsets(topSpace, bottomSpace) }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        }
        loadScores()
        showScores()
    }

    private fun command(block: GameRenderer.() -> Unit) = surface.queueEvent { renderer.block() }

    // ---------- building blocks ----------

    private fun background(color: Int, radius: Float, border: Int = LINE) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * density
        setStroke(dp(1), border)
    }

    private fun label(text: String, size: Float, color: Int = INK, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        includeFontPadding = false
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun button(text: String, color: Int, size: Float = 15f, radius: Float = 12f, onTap: () -> Unit) = Button(this).apply {
        this.text = text
        textSize = size
        setTextColor(INK)
        isAllCaps = false
        typeface = Typeface.DEFAULT_BOLD
        background = background(color, radius)
        stateListAnimator = null
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(14), dp(9), dp(14), dp(9))
        setOnClickListener { onTap() }
    }

    private fun column(vararg children: View) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        children.forEach { addView(it) }
    }

    private fun panel(vararg children: View) = column(*children).apply {
        background = background(PANEL, 10f)
        setPadding(dp(10), dp(4), dp(10), dp(5))
    }

    private fun LinearLayout.weighted(view: View, weight: Float, gap: Int = 6) {
        addView(view, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, weight).apply {
            if (childCount > 0) leftMargin = dp(gap)
        })
    }

    private fun LinearLayout.stacked(view: View, topGap: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) {
        addView(view, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { topMargin = dp(topGap) })
    }

    @SuppressLint("ViewConstructor")
    private class Bar(context: Context, private val color: Int) : View(context) {
        var value = 0f
            set(v) { field = v; invalidate() }
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: android.graphics.Canvas) {
            val h = height.toFloat()
            paint.color = 0x1fffffff
            canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = color
            if (value > 0) canvas.drawRoundRect(0f, 0f, width * min(1f, value), h, h / 2, h / 2, paint)
        }
    }

    // ---------- heads-up display ----------

    private fun buildHud(): View {
        scoreText = label("0", 18f, bold = true)
        levelText = label("1", 18f, bold = true)
        multiplierText = label("×1", 18f, bold = true)
        nextText = label("", 14f, bold = true).apply { minWidth = dp(56) }
        levelBar = Bar(this, GOLD)
        val stats = LinearLayout(this)
        stats.weighted(panel(label("Score", 10f, MUTE), scoreText), 1.6f)
        stats.weighted(panel(label("Level", 10f, MUTE), levelText).also {
            it.addView(levelBar, LinearLayout.LayoutParams(dp(36), dp(4)))
        }, 1f)
        stats.weighted(panel(label("Rainbow", 10f, MUTE), multiplierText), 1f)
        stats.weighted(panel(label("Next", 10f, MUTE), nextText), 1.2f)

        quakeLabel = label("Quake 0%", 10f, MUTE)
        drainLabel = label("Drain 0%", 10f, MUTE)
        quakeBar = Bar(this, 0xffffb547.toInt())
        drainBar = Bar(this, 0xffff5d7a.toInt())
        val gauges = LinearLayout(this)
        gauges.weighted(panel(quakeLabel).also { it.stacked(quakeBar, 3, dp(6)) }, 1f)
        gauges.weighted(panel(drainLabel).also { it.stacked(drainBar, 3, dp(6)) }, 1f)

        soundButton = button("Sound", PANEL, 12f, 99f) {
            sound.muted = !sound.muted
            soundButton.text = if (sound.muted) "Muted" else "Sound"
        }
        val system = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for (b in listOf(button("Pause", PANEL, 12f, 99f) { pause() }, button("View", PANEL, 12f, 99f) { command { toggleView() } }, soundButton)) {
            system.addView(b, LinearLayout.LayoutParams(dp(92), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(6)
                rightMargin = dp(6)
            })
        }

        message = label("", 21f, GOLD, bold = true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(10f, 0f, 3f, Color.BLACK)
        }
        top = column()
        top.stacked(stats)
        top.stacked(gauges, 4)
        top.stacked(system, 4)

        nowText = label("", 15f, bold = true).apply {
            gravity = Gravity.CENTER
            setShadowLayer(6f, 0f, 2f, Color.BLACK)
        }

        val metrics = resources.displayMetrics
        val wide = metrics.widthPixels
        val tall = metrics.heightPixels
        stick = StickView(this) { dx, dy -> command { move(dx, dy) } }
        val stickSize = minOf(dp(150), (wide * .39f).toInt(), (tall * .21f).toInt())
        val buttonSize = minOf(dp(72), (wide * .185f).toInt(), (tall * .1f).toInt())
        val rotateButton = RoundButton(this, 0xff1d63d8.toInt(), 0xff79adff.toInt(), 0xff0d3478.toInt(), false) { down ->
            if (down) command { rotate() }
        }
        dropButton = RoundButton(this, 0xffd62828.toInt(), 0xffff7b7b.toInt(), 0xff7a1010.toInt(), true) { down ->
            command { drop(down) }
        }
        val deck = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), 0, dp(8), 0)
            isMotionEventSplittingEnabled = true
            clipChildren = false
        }
        deck.addView(stick, LinearLayout.LayoutParams(stickSize, stickSize))
        deck.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        deck.addView(ButtonDeck(this, buttonSize, rotateButton, dropButton))

        bottom = column()
        bottom.stacked(nowText)
        bottom.stacked(deck, 4)
        bottom.stacked(GrilleView(this), 2, dp(20))

        val middle = FrameLayout(this)
        middle.addView(message, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        hud = column()
        hud.isMotionEventSplittingEnabled = true
        hud.stacked(top)
        hud.addView(middle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        hud.stacked(bottom)
        return hud
    }

    private fun showHud(h: Hud) {
        scoreText.text = "%,d".format(h.score)
        levelText.text = if (h.free) "Free" else h.level.toString()
        levelBar.value = if (h.free) 0f else h.progress
        multiplierText.text = "×${h.multiplier}"
        nextText.text = h.next
        quakeLabel.text = if (h.free) "Quake off" else "Quake ${h.quake}%"
        drainLabel.text = if (h.free) "Drain off" else "Drain ${h.drain}%"
        quakeBar.value = if (h.free) 0f else h.quake / 100f
        drainBar.value = if (h.free) 0f else h.drain / 100f
        nowText.text = "${h.name}   ${h.hint}"
    }

    private fun showMessage(text: String) {
        message.text = text
        message.removeCallbacks(clearMessage)
        message.postDelayed(clearMessage, 2000)
    }

    // ---------- menu ----------

    private fun buildOverlay(): View {
        heading = label("Aquabasin", 40f, AQUA, bold = true)
        result = label("", 15f).apply { visibility = View.GONE }
        howTo = label(
            "Green up-arrow blocks build land. Close a ring to hold water. The board edge is open.\n\n" +
            "Fireballs on a lake evaporate it. You score and the drain gauge falls.\n\n" +
            "Red down-arrow blocks cut land and calm the quake gauge. A full gauge shakes your walls apart.\n\n" +
            "Ice freezes a lake. Bombs blow holes, which a green block patches.\n\n" +
            "Several separate lakes make a rainbow that multiplies your score.\n\n" +
            "A full drain gauge ends the game.\n\n" +
            "Tap the board to aim, then tap the same spot again to drop.", 14f
        ).apply { visibility = View.GONE }
        val howToggle = label("▸ How to play", 16f, AQUA, bold = true).apply {
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener {
                val open = howTo.visibility != View.VISIBLE
                howTo.visibility = if (open) View.VISIBLE else View.GONE
                text = if (open) "▾ How to play" else "▸ How to play"
            }
        }

        nameField = EditText(this).apply {
            setTextColor(INK)
            textSize = 17f
            setSingleLine(true)
            filters = arrayOf(InputFilter.LengthFilter(12))
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = background(0xff0b1636.toInt(), 10f)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setOnEditorActionListener { _, _, _ -> saveName(); true }
        }
        saveButton = button("Save", TEAL) { saveName() }
        val nameRow = LinearLayout(this)
        nameRow.addView(nameField, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        nameRow.addView(saveButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT).apply { leftMargin = dp(8) })
        namer = column(label("Your name", 14f, bold = true))
        namer.stacked(nameRow, 4)
        namer.visibility = View.GONE

        scoreList = column().apply { visibility = View.GONE }
        val scoreToggle = label("▸ High scores", 16f, AQUA, bold = true).apply {
            setPadding(0, dp(8), 0, dp(8))
            setOnClickListener {
                val open = scoreList.visibility != View.VISIBLE
                scoreList.visibility = if (open) View.VISIBLE else View.GONE
                text = if (open) "▾ High scores" else "▸ High scores"
            }
        }

        val card = column().apply {
            background = background(0xff132552.toInt(), 20f)
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        card.stacked(heading)
        card.stacked(label("Build walls, catch the rain, then boil your lakes away for points.", 15f), 8)
        card.stacked(howToggle)
        card.stacked(howTo)
        card.stacked(result, 4)
        card.stacked(namer, 8)
        card.stacked(scoreToggle)
        card.stacked(scoreList)
        card.stacked(label("Levels. Pick where to start. Speed climbs every $PER_LEVEL pieces.", 15f), 6)
        for (pair in listOf(1, 4, 7, 10).chunked(2)) {
            val row = LinearLayout(this)
            for (level in pair) row.weighted(button("${tierName(level)}\nLevel $level", TEAL) { play(false, level) }, 1f, 8)
            card.stacked(row, 8)
        }
        card.stacked(button("Free play\nNo earthquakes, no drain, steady speed", 0xff2f7d4f.toInt()) { play(true, 1) }, 8)
        resumeButton = button("Resume", TEAL) { resume() }.apply { visibility = View.GONE }
        card.stacked(resumeButton, 8)

        overlay = ScrollView(this).apply {
            setBackgroundColor(0xb8060c20.toInt())
            isFillViewport = true
            clipToPadding = false
        }
        val holder = LinearLayout(this).apply { gravity = Gravity.CENTER }
        holder.addView(card, LinearLayout.LayoutParams(min(dp(420), resources.displayMetrics.widthPixels - dp(32)), LinearLayout.LayoutParams.WRAP_CONTENT))
        overlay.addView(holder)
        return overlay
    }

    private fun hideKeyboard() {
        (getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(nameField.windowToken, 0)
        nameField.clearFocus()
    }

    private fun play(free: Boolean, level: Int) {
        if (namer.visibility == View.VISIBLE) saveName()
        namer.visibility = View.GONE
        entry = null
        hideKeyboard()
        playing = true
        inGame = true
        overlay.visibility = View.GONE
        command { start(free, level) }
    }

    private fun releaseControls() {
        stick.release()
        dropButton.release()
        command { drop(false) }
    }

    private fun pause() {
        if (!playing) return
        playing = false
        releaseControls()
        command { setRunning(false) }
        heading.text = "Paused"
        result.visibility = View.GONE
        resumeButton.visibility = View.VISIBLE
        overlay.visibility = View.VISIBLE
        overlay.scrollTo(0, 0)
    }

    private fun resume() {
        if (!inGame) return
        playing = true
        overlay.visibility = View.GONE
        command { setRunning(true) }
    }

    private fun gameOver(score: Int, level: Int) {
        playing = false
        inGame = false
        releaseControls()
        val name = prefs.getString("name", "Player") ?: "Player"
        val mine = Score(name, score, level)
        val (list, rank) = rankScore(scores, mine)
        scores = list
        entry = if (rank > 0) mine else null
        saveScores()
        showScores()
        heading.text = "Washed out"
        result.text = "Score %,d. ".format(score) + when {
            rank == 1 -> "A new best!"
            rank > 1 -> "Number $rank on the board."
            else -> ""
        }
        result.visibility = View.VISIBLE
        namer.visibility = if (rank > 0) View.VISIBLE else View.GONE
        nameField.setText(name)
        saveButton.text = "Save"
        scoreList.visibility = View.VISIBLE
        resumeButton.visibility = View.GONE
        overlay.visibility = View.VISIBLE
        overlay.scrollTo(0, 0)
    }

    // ---------- high scores ----------

    private fun loadScores() {
        scores = try {
            val array = JSONArray(prefs.getString("scores", "[]"))
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                Score(o.getString("n"), o.getInt("s"), o.getInt("l"))
            }
        } catch (e: org.json.JSONException) {
            emptyList()
        }
    }

    private fun saveScores() {
        val array = JSONArray()
        scores.forEach { array.put(JSONObject().put("n", it.name).put("s", it.points).put("l", it.level)) }
        prefs.edit().putString("scores", array.toString()).apply()
    }

    private fun saveName() {
        val mine = entry ?: return
        mine.name = nameField.text.toString().trim().ifEmpty { "Player" }
        prefs.edit().putString("name", mine.name).apply()
        saveScores()
        showScores()
        saveButton.text = "Saved"
        hideKeyboard()
    }

    private fun showScores() {
        scoreList.removeAllViews()
        if (scores.isEmpty()) scoreList.stacked(label("No scores yet. Finish a levels game to set one.", 14f, MUTE))
        scores.forEachIndexed { i, s ->
            val color = if (s === entry) GOLD else INK
            val row = LinearLayout(this)
            row.addView(label("${i + 1}. ${s.name}", 15f, color, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(label("%,d · Lv %d".format(s.points, s.level), 15f, color))
            scoreList.stacked(row, 4)
        }
    }

    // ---------- lifecycle and keys ----------

    private fun back() {
        when {
            playing -> pause()
            inGame -> resume()
            else -> finish()
        }
    }

    @Deprecated("Used before Android 13")
    override fun onBackPressed() = back()

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (!playing) return super.onKeyDown(keyCode, event)
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> command { move(-1, 0) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> command { move(1, 0) }
            KeyEvent.KEYCODE_DPAD_UP -> command { move(0, -1) }
            KeyEvent.KEYCODE_DPAD_DOWN -> command { move(0, 1) }
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> command { drop(true) }
            KeyEvent.KEYCODE_BUTTON_B -> command { rotate() }
            KeyEvent.KEYCODE_BUTTON_START -> pause()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_A || keyCode == KeyEvent.KEYCODE_SPACE) command { drop(false) }
        return super.onKeyUp(keyCode, event)
    }

    override fun onPause() {
        pause()
        surface.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        surface.onResume()
    }
}
