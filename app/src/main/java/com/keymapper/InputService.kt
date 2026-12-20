package com.keymapper

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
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
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.sqrt

class InputService : AccessibilityService() {

    companion object {
        var inst: InputService? = null
    }

    private val h = Handler(Looper.getMainLooper())
    private val eng = Touch(Executors.newSingleThreadExecutor())
    private val held = HashSet<Int>()
    private var on = true
    private var syncPending = false
    private var lmb = false
    private var rmb = false
    private var camDx = 0f
    private var camDy = 0f
    private var camX = 0f
    private var camY = 0f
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
        eng.upAll()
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
        eng.upAll()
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

    // ---------- касания через Shizuku ----------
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

    private fun kick() {
        if (syncPending) return
        syncPending = true
        h.post { syncPending = false; sync() }
    }

    private fun hold(id: String, want: Boolean, x: Float, y: Float) {
        if (want) eng.down(id, x, y) else eng.up(id)
    }

    private fun sync() {
        if (!on || editView != null) { eng.upAll(); return }
        val (w, hh) = screen()
        val sens = prefs.getFloat("sens", 1.5f)
        val now = SystemClock.uptimeMillis()
        for (item in Layout.items) {
            val (fx, fy) = Layout.pos(this, item)
            val x = (fx * w).coerceIn(1f, w - 1)
            val y = (fy * hh).coerceIn(1f, hh - 1)
            val k = item.key
            when {
                k != null -> hold(item.id, held.contains(k), x, y)
                item.id == "fire" -> hold(item.id, lmb, x, y)
                item.id == "aim" -> hold(item.id, rmb, x, y)
                item.id == "joy" -> {
                    var dx = 0f; var dy = 0f
                    if (held.contains(KeyEvent.KEYCODE_D)) dx += 1f
                    if (held.contains(KeyEvent.KEYCODE_A)) dx -= 1f
                    if (held.contains(KeyEvent.KEYCODE_S)) dy += 1f
                    if (held.contains(KeyEvent.KEYCODE_W)) dy -= 1f
                    if (dx != 0f || dy != 0f) {
                        val r = 0.10f * hh
                        val l = sqrt(dx * dx + dy * dy)
                        if (!eng.isDown("joy")) eng.down("joy", x, y)
                        eng.move("joy", x + dx / l * r, y + dy / l * r)
                    } else {
                        eng.up("joy")
                    }
                }
                item.id == "cam" -> {
                    val cr = 0.2f * hh
                    if (camRelease) {
                        eng.up("cam")
                        camRelease = false
                    } else if (camDx != 0f || camDy != 0f) {
                        if (!eng.isDown("cam")) {
                            camX = x; camY = y
                            eng.down("cam", x, y)
                        }
                        var nx = camX + camDx * sens
                        var ny = camY + camDy * sens
                        camDx = 0f; camDy = 0f
                        lastCam = now
                        val d = hypot(nx - x, ny - y)
                        if (d > cr) {
                            nx = x + (nx - x) / d * cr
                            ny = y + (ny - y) / d * cr
                            camRelease = true
                        }
                        camX = nx; camY = ny
                        eng.move("cam", nx, ny)
                    } else if (eng.isDown("cam") && now - lastCam > 150) {
                        eng.up("cam")
                    }
                }
            }
        }
        if (eng.isDown("cam") || camDx != 0f || camDy != 0f) h.postDelayed({ kick() }, 8)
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
