package com.keymapper

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var status: TextView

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

        val b1 = Button(this)
        b1.text = "1. Включить службу (Спец. возможности)"
        b1.setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(b1)

        val b2 = Button(this)
        b2.text = "2. Редактор раскладки (поверх игры)"
        b2.setOnClickListener {
            val s = InputService.inst
            if (s == null) status.text = "Сначала включи службу KeyMapper"
            else { s.openEditor(); moveTaskToBack(true) }
        }
        col.addView(b2)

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
            "• Открой игру, нажми F9 на клавиатуре, расставь кнопки пальцем и нажми «Готово».\n" +
            "• WASD = джойстик, мышь = камера, ЛКМ/ПКМ = кнопки, остальные клавиши = свои точки.\n" +
            "• F8 = включить/выключить маппинг.\n" +
            "• Клавиша ` (тильда) = отпустить/захватить мышь (например, чтобы нажать что-то в меню).\n" +
            "• Если игра встаёт на паузу и мышь не работает — сними галочку выше и пользуйся только клавиатурой."
        ))
        setContentView(ScrollView(this).also { it.addView(col) })
    }

    override fun onResume() {
        super.onResume()
        status.text = if (InputService.inst != null) "Служба: работает ✅" else "Служба: выключена ❌ (нажми кнопку 1)"
    }
}
