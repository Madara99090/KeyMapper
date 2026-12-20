package com.keymapper

import android.content.Context
import android.view.KeyEvent

object Layout {
    class Item(val id: String, val label: String, val x: Float, val y: Float, val key: Int?)

    val items = listOf(
        Item("joy", "WASD", 0.16f, 0.68f, null),
        Item("cam", "Камера", 0.72f, 0.38f, null),
        Item("fire", "ЛКМ", 0.86f, 0.66f, null),
        Item("aim", "ПКМ", 0.93f, 0.46f, null),
        Item("space", "Пробел", 0.93f, 0.84f, KeyEvent.KEYCODE_SPACE),
        Item("shift", "Shift", 0.05f, 0.88f, KeyEvent.KEYCODE_SHIFT_LEFT),
        Item("ctrl", "Ctrl", 0.80f, 0.88f, KeyEvent.KEYCODE_CTRL_LEFT),
        Item("c", "C", 0.70f, 0.88f, KeyEvent.KEYCODE_C),
        Item("r", "R", 0.60f, 0.88f, KeyEvent.KEYCODE_R),
        Item("e", "E", 0.50f, 0.88f, KeyEvent.KEYCODE_E),
        Item("f", "F", 0.40f, 0.88f, KeyEvent.KEYCODE_F),
        Item("q", "Q", 0.30f, 0.88f, KeyEvent.KEYCODE_Q),
        Item("g", "G", 0.20f, 0.88f, KeyEvent.KEYCODE_G),
        Item("x", "X", 0.10f, 0.50f, KeyEvent.KEYCODE_X),
        Item("z", "Z", 0.10f, 0.40f, KeyEvent.KEYCODE_Z),
        Item("v", "V", 0.10f, 0.30f, KeyEvent.KEYCODE_V),
        Item("b", "B", 0.10f, 0.20f, KeyEvent.KEYCODE_B),
        Item("tab", "Tab", 0.05f, 0.08f, KeyEvent.KEYCODE_TAB),
        Item("k1", "1", 0.35f, 0.08f, KeyEvent.KEYCODE_1),
        Item("k2", "2", 0.42f, 0.08f, KeyEvent.KEYCODE_2),
        Item("k3", "3", 0.49f, 0.08f, KeyEvent.KEYCODE_3),
        Item("k4", "4", 0.56f, 0.08f, KeyEvent.KEYCODE_4)
    )

    val byKey: Map<Int, Item> = items.filter { it.key != null }.associateBy { it.key!! }

    private fun sp(c: Context) = c.getSharedPreferences("km", 0)

    fun pos(c: Context, item: Item): Pair<Float, Float> {
        val s = sp(c)
        return Pair(s.getFloat("x_${item.id}", item.x), s.getFloat("y_${item.id}", item.y))
    }

    fun set(c: Context, id: String, x: Float, y: Float) {
        sp(c).edit().putFloat("x_$id", x).putFloat("y_$id", y).apply()
    }
}
