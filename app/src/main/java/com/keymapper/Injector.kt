package com.keymapper

import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper
import java.lang.reflect.Method
import java.util.concurrent.ExecutorService

object Injector {
    @Volatile var error = ""
    @Volatile var count = 0
    private var im: Any? = null
    private var injectM: Method? = null
    private var setDisplayM: Method? = null

    fun ready(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) { false }

    private fun init(): Boolean {
        if (injectM != null) return true
        if (!ready()) { error = "Shizuku не запущен или нет доступа"; return false }
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) HiddenApiBypass.addHiddenApiExemptions("")
            val binder: IBinder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService("input"))
            val stub = Class.forName("android.hardware.input.IInputManager\$Stub")
            im = stub.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val iface = Class.forName("android.hardware.input.IInputManager")
            injectM = iface.getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)
            setDisplayM = try {
                InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)
            } catch (t: Throwable) { null }
            error = ""
            true
        } catch (t: Throwable) {
            error = (t.cause ?: t).toString()
            false
        }
    }

    fun inject(ev: MotionEvent) {
        try {
            if (init()) {
                try { setDisplayM?.invoke(ev, 0) } catch (_: Throwable) {}
                injectM!!.invoke(im, ev, 0)
                count++
            }
        } catch (t: Throwable) {
            error = (t.cause ?: t).toString()
            injectM = null
        } finally {
            ev.recycle()
        }
    }
}

class Touch(private val ex: ExecutorService) {
    private class P(val key: String, val id: Int, var x: Float, var y: Float)

    private val act = ArrayList<P>()
    private var downTime = 0L

    fun isDown(k: String): Boolean = act.any { it.key == k }

    private fun freeId(): Int {
        var i = 0
        while (act.any { it.id == i }) i++
        return i
    }

    fun down(k: String, x: Float, y: Float) {
        if (isDown(k) || act.size >= 9) return
        act.add(P(k, freeId(), x, y))
        val idx = act.size - 1
        if (act.size == 1) {
            downTime = SystemClock.uptimeMillis()
            send(MotionEvent.ACTION_DOWN)
        } else {
            send(MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
        }
    }

    fun move(k: String, x: Float, y: Float) {
        val p = act.firstOrNull { it.key == k } ?: return
        if (p.x == x && p.y == y) return
        p.x = x
        p.y = y
        send(MotionEvent.ACTION_MOVE)
    }

    fun up(k: String) {
        val idx = act.indexOfFirst { it.key == k }
        if (idx < 0) return
        if (act.size == 1) {
            send(MotionEvent.ACTION_UP)
        } else {
            send(MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT))
        }
        act.removeAt(idx)
    }

    fun upAll() {
        while (act.isNotEmpty()) up(act.last().key)
    }

    private fun send(action: Int) {
        val n = act.size
        val props = Array(n) { i ->
            val pp = MotionEvent.PointerProperties()
            pp.id = act[i].id
            pp.toolType = MotionEvent.TOOL_TYPE_FINGER
            pp
        }
        val coords = Array(n) { i ->
            val c = MotionEvent.PointerCoords()
            c.x = act[i].x
            c.y = act[i].y
            c.pressure = 1f
            c.size = 1f
            c
        }
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(
            downTime, now, action, n, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        ex.execute { Injector.inject(ev) }
    }
}
