package com.kompakt.einktest

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Fixed e-ink sequences. Each ends on a still screen to photograph; a tap goes back to
 * the list. The e-ink mode is whatever the Kompakt app gives this app.
 * The end screens carry a black frame so tools/ghostscore.py can find the panel.
 */
class EinkTestActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var stage: StageView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)   // a session outlasts the screen timeout
        root = FrameLayout(this)
        root.setBackgroundColor(Color.WHITE)
        stage = StageView(this)
        setContentView(root)
        showMenu()
        runNamed(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        runNamed(intent)
    }

    /** adb shell am start -n com.kompakt.einktest/.EinkTestActivity --es test checker */
    private fun runNamed(intent: Intent?) {
        when (intent?.getStringExtra("test")) {
            "white" -> run(listOf(Step(Pattern.WHITE, 0)))
            "checker" -> run(listOf(Step(Pattern.CHECKER, 2000), Step(Pattern.WHITE, 0)))
            "text" -> run(listOf(Step(Pattern.TEXT, 2000), Step(Pattern.WHITE, 0)))
            "split" -> run(splitSteps())
            "scroll" -> run(listOf(Step(Pattern.SCROLL, 4000), Step(Pattern.WHITE, 0)))
            "scrolltext" -> run(listOf(Step(Pattern.SCROLL, 4000), Step(Pattern.TEXT, 0)))
            "menu" -> showMenu()
        }
    }

    /** Each half is driven five times and ends on the opposite ink. */
    private fun splitSteps(): List<Step> {
        val steps = ArrayList<Step>()
        repeat(5) { steps += Step(if (it % 2 == 0) Pattern.SPLIT else Pattern.SPLIT_SWAPPED, 700) }
        steps[steps.size - 1] = Step(Pattern.SPLIT, 0)
        return steps
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
    }

    private fun showMenu() {
        handler.removeCallbacksAndMessages(null)
        window.insetsController?.show(WindowInsets.Type.systemBars())
        root.removeAllViews()
        val list = LinearLayout(this)
        list.orientation = LinearLayout.VERTICAL
        list.setPadding(32, 96, 32, 32)
        val tests = listOf(
            "Reference white" to { run(listOf(Step(Pattern.WHITE, 0))) },
            "Checker, then white" to { run(listOf(Step(Pattern.CHECKER, 2000), Step(Pattern.WHITE, 0))) },
            "Text, then white" to { run(listOf(Step(Pattern.TEXT, 2000), Step(Pattern.WHITE, 0))) },
            "Black and white steps" to { run(splitSteps()) },
            "Scroll, then white" to { run(listOf(Step(Pattern.SCROLL, 4000), Step(Pattern.WHITE, 0))) },
            "Scroll, stay on the text" to { run(listOf(Step(Pattern.SCROLL, 4000), Step(Pattern.TEXT, 0))) },
        )
        for ((label, action) in tests) {
            val row = TextView(this)
            row.text = label
            row.textSize = 20f
            row.setTextColor(Color.BLACK)
            row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(32, 0, 32, 0)
            row.background = GradientDrawable().apply {
                setColor(Color.WHITE)
                setStroke(2, Color.BLACK)
            }
            row.setOnClickListener { action() }
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 88)
            lp.bottomMargin = 16
            list.addView(row, lp)
        }
        root.addView(list)
    }

    private class Step(val pattern: Pattern, val holdMs: Long)

    /** Shows each step for its time; the last one stays until a tap. */
    private fun run(steps: List<Step>) {
        handler.removeCallbacksAndMessages(null)
        window.insetsController?.hide(WindowInsets.Type.systemBars())
        root.removeAllViews()
        root.addView(stage)
        stage.setOnClickListener(null)
        var at = 300L                   // the menu's own refresh first
        for ((i, step) in steps.withIndex()) {
            val last = i == steps.size - 1
            handler.postDelayed({
                stage.show(step.pattern)
                if (last) stage.setOnClickListener { showMenu() }
            }, at)
            at += step.holdMs
        }
    }

    enum class Pattern { WHITE, CHECKER, TEXT, SPLIT, SPLIT_SWAPPED, SCROLL }

    class StageView(context: Context) : View(context) {
        private var pattern = Pattern.WHITE
        private var scrollY0 = 0f
        private val black = Paint().apply { color = Color.BLACK }
        private val text = Paint().apply {
            color = Color.BLACK
            textSize = 30f
            typeface = Typeface.DEFAULT
            isAntiAlias = true
        }
        private val lines = List(120) { n ->
            "%03d The quick brown fox jumps over the lazy dog".format(n)
        }

        fun show(p: Pattern) {
            pattern = p
            scrollY0 = 0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawColor(Color.WHITE)
            when (pattern) {
                Pattern.WHITE -> {}
                Pattern.CHECKER -> {
                    // CELL and FRAME are also in tools/ghostscore.py.
                    var y = FRAME
                    var row = 0
                    while (y < h - FRAME) {
                        var x = FRAME + if (row % 2 == 0) 0f else CELL
                        while (x < w - FRAME) {
                            canvas.drawRect(x, y, minOf(x + CELL, w - FRAME), minOf(y + CELL, h - FRAME), black)
                            x += 2 * CELL
                        }
                        y += CELL
                        row++
                    }
                }
                Pattern.TEXT -> drawText(canvas, 0f)
                Pattern.SPLIT -> canvas.drawRect(0f, 0f, w / 2, h, black)
                Pattern.SPLIT_SWAPPED -> canvas.drawRect(w / 2, 0f, w, h, black)
                Pattern.SCROLL -> {
                    drawText(canvas, scrollY0)
                    scrollY0 += SCROLL_STEP
                    postInvalidateOnAnimation()
                }
            }
            if (pattern != Pattern.SCROLL) {
                // The frame the scoring script finds the panel by.
                canvas.drawRect(0f, 0f, w, FRAME, black)
                canvas.drawRect(0f, h - FRAME, w, h, black)
                canvas.drawRect(0f, 0f, FRAME, h, black)
                canvas.drawRect(w - FRAME, 0f, w, h, black)
            }
        }

        private fun drawText(canvas: Canvas, offset: Float) {
            val pitch = 44f
            val span = pitch * lines.size
            var y = 60f - (offset % span)
            var n = 0
            while (y < height + pitch) {
                if (y > -pitch) canvas.drawText(lines[n % lines.size], 24f, y, text)
                y += pitch
                n++
            }
        }

        companion object {
            const val FRAME = 8f
            const val CELL = 58f
            const val SCROLL_STEP = 12f
        }
    }
}
