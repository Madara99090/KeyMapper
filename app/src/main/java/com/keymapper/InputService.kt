package com.keymapper

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.hypot
import kotlin.math.sqrt

class InputService : AccessibilityService() {

    companion object {
        var inst: InputService? = null
        @Volatile var cancels = 0
        const val TICK = 40L
        const val MIN_HOLD = 70L
    }

    private class Ptr {
        var stroke: StrokeDescription? = null
        var x = 0f; var y = 0f
        var tx = 0f; var ty = 0f
        var want = false
        var needTap = false
        var holdUntil = 0L
    }

    private val h = Handler(Looper.getMainLooper())
    private val ptrs = HashMap<String, Ptr>()
    private val lastIds = ArrayList<String>()
    private val held = HashSet<Int>()
    private var on = true
    private var busy = false
    private var lmb = false
    private var rmb = false
    private var camDx = 0f
    private var camDy = 0f
    private var lastCam = 0L
    private var camRelease = false
    private var capView: View? = null
    private var editView: View? = null
    private val wm by lazy { getSystemService(Context.WINDOW_SERVICE) as WindowManager }
    private val prefs by lazy { getSharedPreferences("km", 0) }
    private val wasd = setOf(KeyEvent.KEYCODE_W, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_S, KeyEvent.KEYCODE_D)

    override fun onServiceConnected() {
        inst = this
        if (on) showCapture()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        inst = null
        hideCapture()
        closeEditor(false)
        super.onDestroy()
    }

    // ---------- клавиатура ----------
    override fun onKeyEvent(e: KeyEvent): Boolean {
        val c = e.keyCode
        val down = e.action == KeyEvent.ACTION_DOWN
        if (down && e.repeatCount == 0) {
            if (c == KeyEvent.KEYCODE_F8) { setOn(!on); return true }
            if (c == KeyEvent.KEYCODE_F7) { releaseAll(); return true }
            if (c == KeyEvent.KEYCODE_F9) {
                if (editView == null) openEditor() else closeEditor(true)
                return true
            }
            if (c == KeyEvent.KEYCODE_GRAVE && on) {
                if (capView == null) showCapture() else hideCapture()
                return true
            }
        }
        if (!on || editView != null) return false
        if (c !in wasd && !Layout.byKey.containsKey(c)) return false
        if (down) held.add(c) else if (e.action == KeyEvent.ACTION_UP) held.remove(c)
        kick()
        return true
    }

    private fun releaseAll() {
        held.clear()
        lmb = false; rmb = false
        camDx = 0f; camDy = 0f
        for ((id, p) in ptrs) {
            p.want = false
            p.holdUntil = 0L
            if (p.stroke != null && (id == "joy" || id == "cam")) p.needTap = true
        }
        kick()
        Toast.makeText(this, "Сброс", Toast.LENGTH_SHORT).show()
    }

    private fun setOn(v: Boolean) {
        on = v
        if (!v) {
            held.clear(); lmb = false; rmb = false
            hideCapture()
            kick()
        } else if (editView == null) {
            showCapture()
        }
        Toast.makeText(this, if (v) "Маппинг ВКЛ" else "Маппинг ВЫКЛ", Toast.LENGTH_SHORT).show()
    }

    fun refresh() {
        hideCapture()
        if (on && editView == null) showCapture()
    }

    // ---------- мышь (захват курсора) ----------
    private fun showCapture() {
        if (capView != null || !prefs.getBoolean("capture", true)) return
        val v = View(this)
        v.isFocusable = true
        v.isFocusableInTouchMode = true
        v.setOnCapturedPointerListener { _, ev -> onMouse(ev); true }
        val lp = WindowManager.LayoutParams(
            1, 1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        wm.addView(v, lp)
        capView = v
        tryCapture(v, 0)
    }

    private fun tryCapture(v: View, n: Int) {
        if (capView !== v || n > 20) return
        v.requestFocus()
        v.requestPointerCapture()
        if (!v.hasPointerCapture()) h.postDelayed({ tryCapture(v, n + 1) }, 200)
    }

    private fun hideCapture() {
        capView?.let {
            try { it.releasePointerCapture() } catch (_: Exception) {}
            try { wm.removeView(it) } catch (_: Exception) {}
        }
        capView = null
        lmb = false; rmb = false
        kick()
    }

    private fun onMouse(ev: MotionEvent) {
        val bs = ev.buttonState
        lmb = bs and MotionEvent.BUTTON_PRIMARY != 0
        rmb = bs and MotionEvent.BUTTON_SECONDARY != 0
        if (ev.actionMasked == MotionEvent.ACTION_MOVE || ev.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            camDx += ev.x
            camDy += ev.y
        }
        kick()
    }

    // ---------- движок касаний ----------
    private fun screen(): Pair<Float, Float> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            Pair(b.width().toFloat(), b.height().toFloat())
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            Pair(m.widthPixels.toFloat(), m.heightPixels.toFloat())
        }
    }

    private fun kick() { if (!busy) h.post { tick() } }

    private fun onBroken() {
        cancels++
        for (id in lastIds) ptrs[id]?.needTap = true
        ptrs.values.forEach { it.stroke = null }
    }

    private fun tick() {
        if (busy) return
        val (w, hh) = screen()
        val sens = prefs.getFloat("sens", 1.5f)
        val now = SystemClock.uptimeMillis()
        fun pt(id: String) = ptrs.getOrPut(id) { Ptr() }
        fun place(id: String, fx: Float, fy: Float, want: Boolean) {
            val p = pt(id)
            if (want && !p.want) p.holdUntil = now + MIN_HOLD
            p.want = want || now < p.holdUntil
            val x = (fx * w).coerceIn(1f, w - 1)
            val y = (fy * hh).coerceIn(1f, hh - 1)
            p.tx = x; p.ty = y
            if (p.stroke == null) { p.x = x; p.y = y }
        }

        if (on && editView == null) {
            for (item in Layout.items) {
                val (fx, fy) = Layout.pos(this, item)
                val k = item.key
                when {
                    k != null -> place(item.id, fx, fy, held.contains(k))
                    item.id == "fire" -> place(item.id, fx, fy, lmb)
                    item.id == "aim" -> place(item.id, fx, fy, rmb)
                    item.id == "joy" -> {
                        var dx = 0f; var dy = 0f
                        if (held.contains(KeyEvent.KEYCODE_D)) dx += 1f
                        if (held.contains(KeyEvent.KEYCODE_A)) dx -= 1f
                        if (held.contains(KeyEvent.KEYCODE_S)) dy += 1f
                        if (held.contains(KeyEvent.KEYCODE_W)) dy -= 1f
                        val want = dx != 0f || dy != 0f
                        val r = 0.10f * hh
                        val cx = fx * w; val cy = fy * hh
                        val p = pt("joy")
                        p.want = want
                        if (p.stroke == null) { p.x = cx; p.y = cy }
                        if (want) {
                            val l = sqrt(dx * dx + dy * dy)
                            p.tx = cx + dx / l * r
                            p.ty = cy + dy / l * r
                        } else { p.tx = p.x; p.ty = p.y }
                    }
                    item.id == "cam" -> {
                        val cx = fx * w; val cy = fy * hh
                        val cr = 0.2f * hh
                        val p = pt("cam")
                        if (camRelease) {
                            p.want = false
                            camRelease = false
                        } else if (camDx != 0f || camDy != 0f) {
                            if (p.stroke == null) { p.x = cx; p.y = cy; p.tx = cx; p.ty = cy }
                            p.want = true
                            var nx = p.tx + camDx * sens
                            var ny = p.ty + camDy * sens
                            camDx = 0f; camDy = 0f
                            lastCam = now
                            val d = hypot(nx - cx, ny - cy)
                            if (d > cr) {
                                nx = cx + (nx - cx) / d * cr
                                ny = cy + (ny - cy) / d * cr
                                camRelease = true
                            }
                            p.tx = nx; p.ty = ny
                        } else if (p.want && now - lastCam > 150) {
                            p.want = false
                        } else if (p.want) {
                            p.tx = p.x; p.ty = p.y
                        }
                    }
                }
            }
        } else {
            ptrs.values.forEach { it.want = false; it.holdUntil = 0L }
        }

        val b = GestureDescription.Builder()
        var n = 0
        lastIds.clear()
        for ((id, p) in ptrs) {
            if (n >= 9) break
            val old = p.stroke
            if (p.needTap) {
                p.needTap = false
                if (!p.want && old == null && (id == "joy" || id == "cam")) {
                    val tp = Path()
                    tp.moveTo(p.x, p.y)
                    b.addStroke(StrokeDescription(tp, 0, 30, false))
                    n++
                    continue
                }
            }
            if (p.want) {
                val path = Path()
                path.moveTo(p.x, p.y)
                if (p.tx != p.x || p.ty != p.y) path.lineTo(p.tx, p.ty)
                val s = if (old == null) StrokeDescription(path, 0, TICK, true)
                else old.continueStroke(path, 0, TICK, true)
                p.stroke = s
                p.x = p.tx; p.y = p.ty
                b.addStroke(s); n++
                lastIds.add(id)
            } else if (old != null) {
                val path = Path()
                path.moveTo(p.x, p.y)
                b.addStroke(old.continueStroke(path, 0, TICK, false))
                p.stroke = null
                n++
                lastIds.add(id)
            }
        }
        if (n == 0) { busy = false; return }
        busy = true
        val ok = dispatchGesture(b.build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                busy = false
                h.post { tick() }
            }
            override fun onCancelled(g: GestureDescription?) {
                onBroken()
                busy = false
                h.postDelayed({ tick() }, 20)
            }
        }, null)
        if (!ok) {
            onBroken()
            busy = false
        }
    }

    // ---------- редактор раскладки ----------
    fun openEditor() {
        if (editView != null) return
        hideCapture()
        val root = FrameLayout(this)
        root.addView(EditorView(this), FrameLayout.LayoutParams(-1, -1))
        val btn = Button(this)
        btn.text = "Готово"
        btn.setOnClickListener { closeEditor(true) }
        root.addView(btn, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        val lp = WindowManager.LayoutParams(
            -1, -1,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        wm.addView(root, lp)
        editView = root
        kick()
    }

    private fun closeEditor(restore: Boolean) {
        editView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
        editView = null
        if (restore && on) showCapture()
    }

    private inner class EditorView(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private var drag: Layout.Item? = null

        private fun radius(item: Layout.Item): Float = when (item.id) {
            "joy" -> 0.10f * height
            "cam" -> 0.20f * height
            else -> 42f
        }

        override fun onDraw(cv: Canvas) {
            cv.drawColor(0x66000000)
            val w = width.toFloat(); val hh = height.toFloat()
            for (item in Layout.items) {
                val (fx, fy) = Layout.pos(context, item)
                val r = radius(item)
                p.style = Paint.Style.FILL
                p.color = 0x884488FF.toInt()
                cv.drawCircle(fx * w, fy * hh, r, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 4f
                p.color = 0xFFFFFFFF.toInt()
                cv.drawCircle(fx * w, fy * hh, r, p)
                p.style = Paint.Style.FILL
                p.textSize = 30f
                p.textAlign = Paint.Align.CENTER
                cv.drawText(item.label, fx * w, fy * hh + 10f, p)
            }
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            val w = width.toFloat(); val hh = height.toFloat()
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    var best: Layout.Item? = null
                    var bd = Float.MAX_VALUE
                    for (item in Layout.items) {
                        val (fx, fy) = Layout.pos(context, item)
                        val d = hypot(ev.x - fx * w, ev.y - fy * hh)
                        if (d <= radius(item) + 20f && d < bd) { bd = d; best = item }
                    }
                    drag = best
                }
                MotionEvent.ACTION_MOVE -> drag?.let {
                    Layout.set(context, it.id, (ev.x / w).coerceIn(0f, 1f), (ev.y / hh).coerceIn(0f, 1f))
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> drag = null
            }
            return true
        }
    }
}
