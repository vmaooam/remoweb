package com.bufferbrowser

import android.content.Context
import java.net.URI
import kotlin.math.abs

/** 웹 영상을 어디까지 봤는지 TV 안에만 저장한다. */
class Positions(context: Context) {
    private val prefs = context.getSharedPreferences("positions", Context.MODE_PRIVATE)

    fun save(url: String, seconds: Double, duration: Double) {
        val key = key(url) ?: return
        val edit = prefs.edit()
        if (!worthKeeping(seconds, duration)) {
            edit.remove(key).apply()
            return
        }
        if (key !in prefs.all && prefs.all.size >= MAX) {
            prefs.all.minByOrNull { (it.value as String).substringAfterLast(' ').toLong() }?.let { edit.remove(it.key) }
        }
        edit.putString(key, "$seconds $duration ${System.currentTimeMillis()}").apply()
    }

    /** 길이가 다르면 다른 영상이므로 0을 준다. */
    fun find(url: String, duration: Double): Double {
        val (seconds, saved) = prefs.getString(key(url) ?: return 0.0, null)?.split(' ') ?: return 0.0
        return if (abs(saved.toDouble() - duration) < 3) seconds.toDouble() else 0.0
    }

    companion object {
        private const val MAX = 300

        /** 사이트 이름은 숫자가 자주 바뀌므로 뺀다. */
        fun key(url: String): String? = runCatching {
            val uri = URI(url.substringBefore('#'))
            uri.rawPath.orEmpty() + (uri.rawQuery?.let { "?$it" } ?: "")
        }.getOrNull()?.takeIf { it.length > 1 }

        /** 막 시작했거나 거의 끝까지 본 영상은 처음부터 튼다. */
        fun worthKeeping(seconds: Double, duration: Double) = seconds > 30 && duration - seconds > maxOf(60.0, duration * 0.03)
    }
}
