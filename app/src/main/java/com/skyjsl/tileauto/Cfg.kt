package com.skyjsl.tileauto

import android.content.Context

/** 설정값 + 캡처 ↔ 터치 서비스가 공유하는 상태 */
object Cfg {
    const val LANES = 4

    // 화면 비율(%) 기준 설정
    @Volatile var leftPct = 11f     // 첫 레인 왼쪽 끝
    @Volatile var rightPct = 89f    // 마지막 레인 오른쪽 끝
    @Volatile var scanPct = 72f     // 감지선 높이 (위 0% ~ 아래 100%)
    @Volatile var holdPct = 84f     // 롱노트 판정선(손을 떼는 기준, 감지선보다 아래)
    @Volatile var darkThr = 80      // 이 값보다 R이 낮으면 '타일'로 판단
    @Volatile var minHoldMs = 45L   // 짧은 탭 최소 누름 시간

    // 실시간 상태
    @Volatile var enabled = false           // 플로팅 버튼 ON/OFF
    @Volatile var capturing = false
    val want = BooleanArray(LANES)          // 지금 감지선에 타일이 있는가
    val edge = BooleanArray(LANES)
    val long = BooleanArray(LANES)          // 지금 들어온 타일이 롱노트(파란색)인가          // 새 타일이 막 들어옴(눌렀다 떼야 함)
    @Volatile var screenW = 1080
    @Volatile var screenH = 2400

    fun laneCenterX(i: Int): Float {
        val l = screenW * leftPct / 100f
        val r = screenW * rightPct / 100f
        val w = (r - l) / LANES
        return l + w * (i + 0.5f)
    }
    fun laneWidth(): Float = screenW * (rightPct - leftPct) / 100f / LANES
    fun scanY(): Float = screenH * scanPct / 100f
    fun holdY(): Float = screenH * maxOf(holdPct, scanPct) / 100f

    fun load(c: Context) {
        val p = c.getSharedPreferences("cfg", Context.MODE_PRIVATE)
        leftPct = p.getFloat("left", leftPct)
        rightPct = p.getFloat("right", rightPct)
        scanPct = p.getFloat("scan", scanPct)
        darkThr = p.getInt("thr", darkThr)
        holdPct = p.getFloat("hold2", holdPct)
    }
    fun save(c: Context) {
        c.getSharedPreferences("cfg", Context.MODE_PRIVATE).edit()
            .putFloat("left", leftPct).putFloat("right", rightPct)
            .putFloat("scan", scanPct).putInt("thr", darkThr).putFloat("hold2", holdPct).apply()
    }
}
