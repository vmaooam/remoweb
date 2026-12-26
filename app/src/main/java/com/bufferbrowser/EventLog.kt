package com.bufferbrowser

import android.app.ActivityManager
import android.content.Context
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 문제 확인용 기록. 기기 안에만 두고, 연결된 태블릿이 요청할 때만 내준다. */
object EventLog {
    private const val MAX = 64 * 1024
    private var last = ""

    @Synchronized fun add(context: Context, text: String) {
        if (text == last) return
        last = text
        runCatching {
            val file = file(context)
            if (file.length() > MAX) file.writeText(file.readText().takeLast(MAX / 2).substringAfter('\n'))
            val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date())
            file.appendText("$time $text\n")
        }
    }

    @Synchronized fun read(context: Context) = runCatching { file(context).readText() }.getOrDefault("")

    /** 보낸 부분만 지운다. 보내는 사이에 더해진 기록은 남는다. */
    @Synchronized fun remove(context: Context, sent: String) {
        runCatching { file(context).run { writeText(readText().removePrefix(sent)) } }
    }

    fun ram(context: Context): String {
        val info = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
        return "남은 RAM ${info.availMem shr 20}/${info.totalMem shr 20}MB"
    }

    /** 토큰이 남지 않게 사이트와 파일 이름만 적는다. */
    fun short(url: String): String {
        val clean = url.substringBefore('?').substringBefore('#')
        val host = runCatching { URI(clean).host }.getOrNull() ?: return "?"
        return "$host/…/${clean.substringAfterLast('/').take(40)}"
    }

    private fun file(context: Context) = File(context.filesDir, "events.log")
}
