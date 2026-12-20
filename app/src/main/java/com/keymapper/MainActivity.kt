package com.keymapper

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import rikka.shizuku.Shizuku

class MainActivity : Activity() {
    private lateinit var status: TextView
    private val permListener = Shizuku.OnRequestPermissionResultListener { _, _ -> refreshStatus() }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        val p = getSharedPreferences("km", 0)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(pad, pad, pad, pad)

        fun tv(t: String): TextView {
            val v = TextView(this)
            v.text = t; v.textSize = 16f
            v.setPadding(0, pad / 2, 0, pad / 2)
            return v
        }

        status = tv("")
        col.addView(status)

        val b0 = Button(this)
        b0.text = "1. Открыть Shizuku (запусти там сервис)"
        b0.setOnClickListener {
            val i = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            if (i != null) startActivity(i) else status.text = "Shizuku не установлен"
        }
        col.addView(b0)

        val b1 = Button(this)
        b1.text = "2. Выдать доступ Shizuku"
        b1.setOnClickListener {
            try {
                if (Shizuku.pingBinder()) Shizuku.requestPermission(1001)
                else status.text = "Сначала запусти Shizuku (кнопка 1)"
            } catch (t: Throwable) { status.text = "Ошибка: $t" }
        }
        col.addView(b1)

        val b2 = Button(this)
        b2.text = "3. Включить службу (Спец. возможности)"
        b2.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(b2)

        val b3 = Button(this)
        b3.text = "4. Редактор раскладки (поверх игры)"
        b3.setOnClickListener {
            val s = InputService.inst
            if (s == null) status.text = "Сначала включи службу KeyMapper"
            else { s.openEditor(); moveTaskToBack(true) }
        }
        col.addView(b3)

        col.addView(tv("Чувствительность мыши"))
        val sb = SeekBar(this)
        sb.max = 100
        sb.progress = (p.getFloat("sens", 1.5f) * 20).toInt().coerceIn(1, 100)
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, v: Int, u: Boolean) {
                p.edit().putFloat("sens", v.coerceAtLeast(1) / 20f).apply()
            }
            override fun onStartTrackingTouch(s: SeekBar?) {}
            override fun onStopTrackingTouch(s: SeekBar?) {}
        })
        col.addView(sb)

        val cb = CheckBox(this)
        cb.text = "Мышь управляет камерой (захват курсора)"
        cb.isChecked = p.getBoolean("capture", true)
        cb.setOnCheckedChangeListener { _, v ->
            p.edit().putBoolean("capture", v).apply()
            InputService.inst?.refresh()
        }
        col.addView(cb)

        col.addView(tv(
            "Как пользоваться:\n" +
            "• Открой игру, нажми F9 на клавиатуре, расставь круги по кнопкам игры и нажми «Готово».\n" +
            "• WASD = джойстик, мышь = камера, ЛКМ/ПКМ = кнопки, остальные клавиши = свои точки.\n" +
            "• F8 = включить/выключить маппинг, F7 = сбросить все касания.\n" +
            "• Клавиша ` (тильда) = отпустить/захватить мышь."
        ))
        setContentView(ScrollView(this).also { it.addView(col) })
        try { Shizuku.addRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
    }

    override fun onDestroy() {
        try { Shizuku.removeRequestPermissionResultListener(permListener) } catch (_: Throwable) {}
        super.onDestroy()
    }

    private fun refreshStatus() {
        val shz = try { Shizuku.pingBinder() } catch (t: Throwable) { false }
        val perm = shz && try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) { false }
        val err = Injector.error
        runOnUiThread {
            status.text = "Служба спец. возможностей: " + (if (InputService.inst != null) "✅" else "❌") +
                "\nShizuku запущен: " + (if (shz) "✅" else "❌") +
                "\nДоступ Shizuku: " + (if (perm) "✅" else "❌") +
                "\nКасаний отправлено: ${Injector.count}" +
                (if (err.isNotEmpty()) "\nОшибка: $err" else "")
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }
}
