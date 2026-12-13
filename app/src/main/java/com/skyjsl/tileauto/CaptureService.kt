package com.skyjsl.tileauto

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.DisplayMetrics
import android.view.WindowManager

/** 화면을 실시간 캡처해 감지선 위의 타일을 찾는 서비스 */
class CaptureService : Service() {
    private var projection: MediaProjection? = null
    private var vd: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var thread: HandlerThread? = null
    private val prev = BooleanArray(Cfg.LANES)
    private val SCALE = 2 // 절반 해상도로 캡처 (속도)
    private val light = IntArray(Cfg.LANES)
    private val OFFS = floatArrayOf(-0.38f, -0.3f, -0.24f, 0.24f, 0.3f, 0.38f)

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "STOP") { stopSelf(); return START_NOT_STICKY }
        startFg()
        val code = intent?.getIntExtra("code", 0) ?: 0
        val data: Intent? = getData(intent)
        if (data == null) { stopSelf(); return START_NOT_STICKY }
        startCapture(code, data)
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun getData(intent: Intent?): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent?.getParcelableExtra("data", Intent::class.java)
        else intent?.getParcelableExtra("data")

    private fun startFg() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("cap", "화면 감지", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 1,
            Intent(this, CaptureService::class.java).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "cap")
            .setContentTitle("타일 자동 — 화면 감지 중")
            .setSmallIcon(android.R.drawable.ic_media_play)
            .addAction(Notification.Action.Builder(null, "중지", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29)
            startForeground(7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        else startForeground(7, n)
    }

    private fun startCapture(code: Int, data: Intent) {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(dm)
        Cfg.screenW = dm.widthPixels
        Cfg.screenH = dm.heightPixels
        val w = dm.widthPixels / SCALE
        val h = dm.heightPixels / SCALE

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = mpm.getMediaProjection(code, data) ?: run { stopSelf(); return }
        projection = mp
        thread = HandlerThread("cap").also { it.start() }
        val handler = Handler(thread!!.looper)
        mp.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { stopSelf() }
        }, handler)

        reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2).also { r ->
            r.setOnImageAvailableListener({ analyze(it) }, handler)
        }
        vd = mp.createVirtualDisplay("tileauto", w, h, dm.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader!!.surface, null, handler)
        Cfg.capturing = true
        TapService.instance?.onCaptureState()
    }

    /** 한 프레임 분석: 각 레인의 감지선 위 3점 중 2점 이상이 어두우면 '타일 있음' */
    private fun analyze(r: ImageReader) {
        val img = try { r.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            val plane = img.planes[0]
            val buf = plane.buffer
            val rs = plane.rowStride
            val ps = plane.pixelStride
            val iw = img.width; val ih = img.height
            val y = (Cfg.scanY() / SCALE).toInt().coerceIn(0, ih - 1)
            val lw = Cfg.laneWidth() / SCALE
            val thr = Cfg.darkThr
            var changed = false
            for (i in 0 until Cfg.LANES) {
                val cx = Cfg.laneCenterX(i) / SCALE
                var dark = 0
                // 롱노트 가운데 흰 줄·동그라미를 피하려고 중앙에서 비켜서 6점 샘플
                for (f in OFFS) {
                    val x = (cx + lw * f).toInt().coerceIn(0, iw - 1)
                    val idx = y * rs + x * ps
                    val red = buf.get(idx).toInt() and 0xff
                    val green = buf.get(idx + 1).toInt() and 0xff
                    if (red < thr && green < 170) dark++
                }
                val now: Boolean
                if (!prev[i]) {
                    // 새로 누르기: 6점 중 4점 이상 어두울 때
                    now = dark >= 4
                    light[i] = 0
                } else {
                    // 누르는 중: 1점이라도 어두우면 유지, 2프레임 연속 밝아야 뗌
                    // (롱노트 동그라미·흰 줄이 지나갈 때 손이 떨어지던 문제 수정)
                    if (dark >= 1) { light[i] = 0; now = true }
                    else { light[i]++; now = light[i] < 2 }
                }
                if (now && !prev[i]) Cfg.edge[i] = true
                if (now != prev[i]) changed = true
                prev[i] = now
                Cfg.want[i] = now
            }
            if (changed) TapService.instance?.kick()
        } finally { img.close() }
    }

    override fun onDestroy() {
        Cfg.capturing = false
        Cfg.enabled = false
        for (i in 0 until Cfg.LANES) { Cfg.want[i] = false; Cfg.edge[i] = false }
        TapService.instance?.onCaptureState()
        vd?.release(); reader?.close(); projection?.stop(); thread?.quitSafely()
        super.onDestroy()
    }
}
