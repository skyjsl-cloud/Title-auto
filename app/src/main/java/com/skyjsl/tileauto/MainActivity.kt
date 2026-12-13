package com.skyjsl.tileauto

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.*

class MainActivity : Activity() {
    private lateinit var status: TextView

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        Cfg.load(this)
        if (Build.VERSION.SDK_INT >= 33)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }

        col.addView(TextView(this).apply {
            text = "타일 자동 터치"; textSize = 24f; setTextColor(Color.BLACK)
        })
        status = TextView(this).apply { textSize = 15f; setPadding(0, pad / 2, 0, pad / 2) }
        col.addView(status)

        col.addView(btn("① 접근성 서비스 켜기") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        col.addView(btn("② 화면 감지 시작 (전체 화면 선택)") {
            if (TapService.instance == null) {
                Toast.makeText(this, "먼저 접근성에서 '타일 자동'을 켜 주세요", Toast.LENGTH_LONG).show()
            } else {
                val mpm = getSystemService(MediaProjectionManager::class.java)
                startActivityForResult(mpm.createScreenCaptureIntent(), 1)
            }
        })
        col.addView(btn("감지 중지") {
            startService(Intent(this, CaptureService::class.java).setAction("STOP"))
            updateStatus()
        })

        col.addView(TextView(this).apply {
            text = "\n③ 게임 화면에서 왼쪽의 [자동 OFF] 동그라미를 눌러 ON.\n" +
                    "빨간 점이 각 레인 가운데, 판정 위치에 오도록 아래 값을 맞추세요.\n" +
                    "타일이 지나가는데 점이 초록으로 안 바뀌면 '어두움 기준'을 올리세요."
            textSize = 14f
        })

        col.addView(slider("왼쪽 끝", 0, 50, Cfg.leftPct.toInt()) { Cfg.leftPct = it.toFloat() })
        col.addView(slider("오른쪽 끝", 50, 100, Cfg.rightPct.toInt()) { Cfg.rightPct = it.toFloat() })
        col.addView(slider("감지선 높이 (위↔아래)", 30, 95, Cfg.scanPct.toInt()) { Cfg.scanPct = it.toFloat() })
        col.addView(slider("롱노트 판정선 (파란 점)", 50, 98, Cfg.holdPct.toInt()) { Cfg.holdPct = it.toFloat() })
        col.addView(slider("어두움 기준", 30, 150, Cfg.darkThr) { Cfg.darkThr = it })

        col.addView(TextView(this).apply {
            text = "\n팁: 빠른 곡에서 늦게 눌리면 감지선을 조금 위로 올리세요."
            textSize = 13f
        })
        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() { super.onResume(); updateStatus() }

    private fun updateStatus() {
        val acc = if (TapService.instance != null) "켜짐 ✅" else "꺼짐 ❌"
        val cap = if (Cfg.capturing) "감지 중 ✅" else "멈춤"
        status.text = "접근성: $acc   화면 감지: $cap"
    }

    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        if (req == 1 && res == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java)
                .putExtra("code", res).putExtra("data", data)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
            Toast.makeText(this, "감지 시작! 게임으로 이동하세요", Toast.LENGTH_SHORT).show()
            status.postDelayed({ updateStatus() }, 800)
        }
    }

    private fun btn(t: String, f: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; setOnClickListener { f() }
    }

    private fun slider(label: String, min: Int, max: Int, v: Int, set: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 20, 0, 0) }
        val tv = TextView(this).apply { textSize = 15f; setTextColor(Color.BLACK) }
        fun show(x: Int) { tv.text = "$label: $x" + if (label.startsWith("어두움")) "" else "%" }
        show(v)
        val sb = SeekBar(this).apply {
            this.max = max - min
            progress = v - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) {
                    val x = p + min; set(x); show(x)
                    Cfg.save(this@MainActivity); TapService.instance?.refresh()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(tv); box.addView(sb)
        box.gravity = Gravity.START
        return box
    }
}
