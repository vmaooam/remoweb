package com.bufferbrowser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View

/** 리모컨 방향키로 움직이는 마우스 커서. 확인 키는 커서 위치를 터치한다. */
class CursorView(
    context: Context,
    private val target: View,
    private val onEdge: (dx: Int, dy: Int) -> Unit,
    private val onMove: (y: Float) -> Unit,
    private val onDoubleOk: () -> Unit,
    private val onTap: (x: Float, y: Float) -> Unit,
) : View(context) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC2979FF.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }
    private var px = -1f
    private var py = -1f
    private val hide = Runnable { visibility = INVISIBLE }
    private val singleTap = Runnable { tapPending = false; tap() }
    private var tapPending = false

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (px < 0) { px = w / 2f; py = h / 2f }
        px = px.coerceIn(0f, w - 1f)
        py = py.coerceIn(0f, h - 1f)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawCircle(px, py, 9 * density, fill)
        canvas.drawCircle(px, py, 9 * density, ring)
    }

    /** 4초 동안 안 쓰면 영상을 가리지 않게 숨긴다. */
    fun wake() {
        visibility = VISIBLE
        removeCallbacks(hide)
        postDelayed(hide, 4_000)
    }

    fun sleep() {
        removeCallbacks(hide)
        visibility = INVISIBLE
    }

    fun onKey(event: KeyEvent): Boolean {
        val (dx, dy) = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1 to 0
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1 to 0
            KeyEvent.KEYCODE_DPAD_UP -> 0 to -1
            KeyEvent.KEYCODE_DPAD_DOWN -> 0 to 1
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                wake()
                if (event.action == KeyEvent.ACTION_UP) ok()
                return true
            }
            else -> return false
        }
        wake()
        if (event.action == KeyEvent.ACTION_DOWN) {
            // 누르고 있을수록 빨라진다.
            val step = (10 + minOf(event.repeatCount, 20) * 2) * density
            val nx = px + dx * step
            val ny = py + dy * step
            if (nx < 0 || nx >= width || ny < 0 || ny >= height) onEdge(dx, dy)
            px = nx.coerceIn(0f, width - 1f)
            py = ny.coerceIn(0f, height - 1f)
            invalidate()
            onMove(py)
        }
        return true
    }

    /** 두 번 누르기와 구분하려고 클릭을 잠깐 늦춘다. 두 번 누르면 클릭은 하지 않는다. */
    private fun ok() {
        if (tapPending) {
            removeCallbacks(singleTap)
            tapPending = false
            onDoubleOk()
        } else {
            tapPending = true
            postDelayed(singleTap, DOUBLE_MS)
        }
    }

    private fun tap() {
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(now, now + if (action == MotionEvent.ACTION_UP) 50 else 0, action, px, py, 0)
            target.dispatchTouchEvent(e)
            e.recycle()
        }
        onTap(px, py)
    }

    private companion object { const val DOUBLE_MS = 350L }
}
