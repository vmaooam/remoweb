package com.bufferbrowser

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.SystemClock
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 새 버전 확인과 설치. 서버에는 version.json {"code":5,"name":"0.5","apk":"remoweb-0.5.apk","notes":"...","awake":1}과 APK를 둔다.
 * awake는 "잠들지 않기" 앱(awake.apk)의 versionCode다. 그 앱에는 인터넷 권한이 없어 리모웹이 대신 확인한다.
 * 서명이 다른 APK와 낮은 버전은 안드로이드가 거부한다.
 */
object Updater {
    const val AWAKE = "com.bufferbrowser.awake"
    private const val AWAKE_APK = "awake.apk"
    private const val EVERY_MS = 6 * 3_600_000L
    @Volatile private var checkedAt = -EVERY_MS

    /** 앱을 끝내도 프로세스는 남으므로, 다시 켜면 새로 확인하게 한다. */
    fun reset() { checkedAt = -EVERY_MS }

    fun check(activity: Activity) {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt < EVERY_MS) return
        checkedAt = now
        Thread {
            runCatching {
                val json = JSONObject(connect("version.json").inputStream.bufferedReader().readText())
                val awake = runCatching { PackageInfoCompat.getLongVersionCode(activity.packageManager.getPackageInfo(AWAKE, 0)) }.getOrDefault(Long.MAX_VALUE)
                val (title, notes, apk) = when {
                    json.getInt("code") > BuildConfig.VERSION_CODE -> Triple("새 버전 ${json.getString("name")}이 있습니다", json.optString("notes"), json.getString("apk"))
                    json.optLong("awake") > awake -> Triple("잠들지 않기 앱의 새 버전이 있습니다", "", AWAKE_APK)
                    else -> return@Thread
                }
                activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) ask(activity, title, notes, apk) }
            }.onFailure {
                checkedAt = -EVERY_MS // TV를 막 켜서 인터넷이 아직이면 다음에 화면이 뜰 때 다시 확인한다.
                EventLog.add(activity.applicationContext, "업데이트 확인 실패: $it")
            }
        }.start()
    }

    fun installAwake(activity: Activity) = download(activity, AWAKE_APK)

    private fun ask(activity: Activity, title: String, notes: String, apk: String) {
        AlertDialog.Builder(activity).setTitle(title)
            .setMessage(notes)
            .setPositiveButton("업데이트") { _, _ -> download(activity, apk) }
            .setNegativeButton("나중에", null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus() // 리모컨으로 바로 누를 수 있게
    }

    /** 다 받을 때까지 안내를 띄워 둔다. 설치 화면이 안 떴거나 그냥 닫혔으면 이 창에서 다시 연다.
     *  닫기 버튼을 두면 받는 동안 선택이 거기 가 있어 확인을 한 번 더 누를 때 닫힌다. 닫을 때는 뒤로를 쓴다. */
    private fun download(activity: Activity, apk: String) {
        val context = activity.applicationContext
        val file = File(context.cacheDir, "update/remoweb.apk").apply { parentFile?.mkdirs() }
        val dialog = AlertDialog.Builder(activity).setTitle("내려받는 중입니다").setMessage("0%")
            .setPositiveButton("설치", null).show()
        dialog.setCanceledOnTouchOutside(false)
        val button = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        button.isEnabled = false
        button.setOnClickListener { install(activity, file) } // 눌러도 창은 닫지 않는다.
        Thread {
            runCatching {
                val started = SystemClock.elapsedRealtime()
                val connection = connect(apk)
                val total = connection.contentLength
                connection.inputStream.use { input ->
                    file.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var done = 0L
                        var shown = 0L
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            val percent = if (total > 0) done * 100 / total else 0
                            if (percent > shown) activity.runOnUiThread { dialog.setMessage("$percent%") }
                            shown = percent
                        }
                    }
                }
                EventLog.add(context, "받음 $apk · ${(SystemClock.elapsedRealtime() - started) / 1000}초")
                activity.runOnUiThread {
                    if (!dialog.isShowing || activity.isDestroyed) return@runOnUiThread
                    dialog.setTitle("다 받았습니다")
                    dialog.setMessage("설치 화면이 안 보이면 설치를 눌러 주세요")
                    button.isEnabled = true
                    button.requestFocus()
                    install(activity, file)
                    if (apk == AWAKE_APK) dialog.dismiss() // 리모웹은 꺼지지 않으므로 설치하고 돌아오면 창이 남는다.
                }
            }.onFailure {
                activity.runOnUiThread { if (!activity.isDestroyed) dialog.dismiss() }
                failed(context, it.toString())
            }
        }.start()
    }

    /** 안드로이드의 설치 화면에 맡긴다. 설치하면서 앱이 꺼져도 그 화면은 남아 "열기"로 바로 다시 켤 수 있다. */
    private fun install(activity: Activity, file: File) {
        runCatching {
            activity.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(FileProvider.getUriForFile(activity, "${activity.packageName}.files", file), "application/vnd.android.package-archive")
                    // 지난 업데이트에서 "열기"를 누르면 설치 앱의 빈 화면이 남는다. 치우지 않으면 새 설치 화면 대신 그것만 불려 나온다.
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            EventLog.add(activity, "설치 화면 부름")
        }.onFailure { failed(activity.applicationContext, it.toString()) }
    }

    private fun failed(context: Context, reason: String) {
        EventLog.add(context, "업데이트 실패: $reason")
        Handler(context.mainLooper).post { Toast.makeText(context, "업데이트하지 못했습니다: $reason", Toast.LENGTH_LONG).show() }
    }

    private fun connect(name: String) = (URL(BuildConfig.UPDATE_URL + name).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 30_000
        useCaches = false
        check(responseCode == 200) { "HTTP $responseCode" }
    }
}
