package com.bufferbrowser.awake

import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 켬/끔 설정과 TV가 꺼져 있던 기록. */
object Awake {
    private fun prefs(context: Context) = context.getSharedPreferences("awake", Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean("on", true)

    fun set(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean("on", on).apply()
        apply(context)
    }

    fun apply(context: Context) {
        val service = Intent(context, AwakeService::class.java)
        if (isOn(context)) context.startForegroundService(service) else context.stopService(service)
    }

    fun records(context: Context) = prefs(context).getString("records", "")!!

    fun record(context: Context, offMs: Long, sleptMs: Long) {
        val time = SimpleDateFormat("M월 d일 HH:mm", Locale.KOREA).format(Date())
        val line = "$time 켜짐 · ${span(offMs)} 꺼져 있었음 · 잠든 시간 ${if (sleptMs < 1000) "없음" else span(sleptMs)}"
        prefs(context).edit().putString("records", (listOf(line) + records(context).lines()).take(10).joinToString("\n").trim()).apply()
    }

    private fun span(ms: Long): String {
        val s = ms / 1000
        return if (s < 60) "${s}초" else if (s < 3600) "${s / 60}분" else "${s / 3600}시간 ${s / 60 % 60}분"
    }
}
