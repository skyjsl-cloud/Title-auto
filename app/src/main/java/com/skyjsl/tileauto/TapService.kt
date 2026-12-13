package com.skyjsl.tileauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.GestureDescription.StrokeDescription
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

/** 접근성 서비스: 실제 터치(탭/길게 누르기) + 화면 위 표시(감지선, ON/OFF 버튼) */
class TapService : AccessibilityService() {
    companion object { @Volatile var instance: TapService? = null }

    private val main = Handler(Looper.getMainLooper())
    private val SLICE = 30L
    private val held = arrayOfNulls<StrokeDescription>(Cfg.LANES)
    private val heldX = FloatArray(Cfg.LANES)
    private val heldY = FloatArray(Cfg.LANES)
    private val pressAt = LongArray(Cfg.LANES)
    private var busy = false

    private var wm: WindowManager? = null
    private var marker: MarkerView? = null
    private var button: TextView? = null
    private var btnLp: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        instance = this
        Cfg.load(this)
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        onCaptureState()
    }
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onDestroy() { instance = null; hideOverlay(); super.onDestroy() }

    // ───────── 터치 처리 ─────────
    fun kick() = main.post { marker?.invalidate(); if (!busy) step() }

    private fun pt(x: Float, y: Float) = Path().apply { moveTo(x, y); lineTo(x, y) }

    /** 30ms 단위로 손가락 상태를 이어가며 갱신 (누르기 / 유지 / 떼기) */
    private fun step() {
        val b = GestureDescription.Builder()
        var n = 0
        val now = SystemClock.uptimeMillis()
        for (i in 0 until Cfg.LANES) {
            val prev = held[i]
            val want = Cfg.enabled && Cfg.want[i]
            if (prev != null) {
                val minOk = now - pressAt[i] >= Cfg.minHoldMs
                val release = !Cfg.enabled || (minOk && (!want || Cfg.edge[i]))
                if (release) {
                    b.addStroke(prev.continueStroke(pt(heldX[i], heldY[i]), 0, 1, false)) // 손 떼기
                    held[i] = null
                } else {
                    val s = prev.continueStroke(pt(heldX[i], heldY[i]), 0, SLICE, true) // 계속 누름
                    b.addStroke(s); held[i] = s
                }
                n++
            } else if (Cfg.enabled && (want || Cfg.edge[i])) {
                Cfg.edge[i] = false
                // 롱노트는 판정선(동그라미가 멈추는 곳)을 눌러 끝까지 노트 위에 손가락이 있게 함
                val x = Cfg.laneCenterX(i); val y = if (Cfg.long[i]) Cfg.holdY() else Cfg.scanY()
                val s = StrokeDescription(pt(x, y), 0, SLICE, true) // 새로 누름
                b.addStroke(s); held[i] = s
                heldX[i] = x; heldY[i] = y; pressAt[i] = now
                n++
            } else {
                Cfg.edge[i] = false
            }
        }
        if (n == 0) { busy = false; return }
        busy = true
        val ok = dispatchGesture(b.build(), object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) { busy = false; step() }
            override fun onCancelled(g: GestureDescription?) {
                busy = false
                for (i in 0 until Cfg.LANES) held[i] = null
                main.postDelayed({ if (!busy) step() }, 10)
            }
        }, main)
        if (!ok) { busy = false; for (i in 0 until Cfg.LANES) held[i] = null }
    }

    // ───────── 화면 표시 ─────────
    fun onCaptureState() = main.post { if (Cfg.capturing) showOverlay() else hideOverlay() }
    fun refresh() = main.post { marker?.invalidate() }

    @SuppressLint("ClickableViewAccessibility")
    private fun showOverlay() {
        val w = wm ?: return
        if (marker == null) {
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                        WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            if (Build.VERSION.SDK_INT >= 28) lp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            lp.gravity = Gravity.TOP or Gravity.START
            marker = MarkerView(this).also { w.addView(it, lp) }
        }
        if (button == null) {
            val d = (64 * resources.displayMetrics.density).toInt()
            val lp = WindowManager.LayoutParams(d, d,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT)
            lp.gravity = Gravity.TOP or Gravity.START
            lp.x = 0; lp.y = (Cfg.screenH * 0.42f).toInt()
            btnLp = lp
            val tv = TextView(this).apply {
                gravity = Gravity.CENTER
                textSize = 13f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            }
            updateButton(tv)
            var downX = 0f; var downY = 0f; var sx = 0; var sy = 0; var moved = false
            tv.setOnTouchListener { v, e ->
                when (e.action) {
                    MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; sx = lp.x; sy = lp.y; moved = false }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX; val dy = e.rawY - downY
                        if (Math.abs(dx) + Math.abs(dy) > 15) moved = true
                        if (moved) { lp.x = sx + dx.toInt(); lp.y = sy + dy.toInt(); w.updateViewLayout(v, lp) }
                    }
                    MotionEvent.ACTION_UP -> if (!moved) {
                        Cfg.enabled = !Cfg.enabled
                        updateButton(v as TextView)
                        kick()
                    }
                }
                true
            }
            button = tv
            w.addView(tv, lp)
        }
    }

    private fun updateButton(tv: TextView) {
        tv.text = if (Cfg.enabled) "자동\nON" else "자동\nOFF"
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (Cfg.enabled) 0xDD22AA55.toInt() else 0xCC444444.toInt())
            setStroke(3, Color.WHITE)
        }
    }

    private fun hideOverlay() {
        val w = wm ?: return
        marker?.let { try { w.removeView(it) } catch (_: Exception) {} }
        button?.let { try { w.removeView(it) } catch (_: Exception) {} }
        marker = null; button = null
    }

    /** 감지선 위치 표시: 감지선 바로 아래에 레인별 점 (감지하면 초록) */
    class MarkerView(c: Context) : View(c) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xAAFF3355.toInt(); strokeWidth = 4f
        }
        override fun onDraw(cv: Canvas) {
            // 감지선 자체를 덮으면 캡처에 섞이므로 30px 아래에 표시
            val y = Cfg.scanY() + 30f
            val lw = Cfg.laneWidth()
            for (i in 0 until Cfg.LANES) {
                val x = Cfg.laneCenterX(i)
                cv.drawLine(x - lw / 2 + 6, y, x - lw * 0.38f, y, line)
                cv.drawLine(x + lw * 0.38f, y, x + lw / 2 - 6, y, line)
                fill.color = if (Cfg.want[i]) 0xFF22DD66.toInt() else 0xAAFF3355.toInt()
                cv.drawCircle(x, y, 11f, fill)
                // 롱노트 판정선 표시 (파란 점)
                fill.color = 0xCC2266FF.toInt()
                cv.drawCircle(x, Cfg.holdY() + 30f, 9f, fill)
            }
        }
    }
}
