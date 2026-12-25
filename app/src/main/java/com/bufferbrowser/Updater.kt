package com.bufferbrowser

import android.app.Activity
import android.app.AlertDialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Handler
import android.os.SystemClock
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 새 버전 확인과 설치. 서버에는 version.json {"code":5,"name":"0.5","apk":"remoweb-0.5.apk","notes":"..."}과 APK를 둔다.
 * 서명이 다른 APK와 낮은 버전은 안드로이드가 거부한다.
 */
object Updater {
    private const val EVERY_MS = 6 * 3_600_000L
    @Volatile private var checkedAt = -EVERY_MS

    fun check(activity: Activity) {
        val now = SystemClock.elapsedRealtime()
        if (now - checkedAt < EVERY_MS) return
        checkedAt = now
        Thread {
            runCatching {
                val json = JSONObject(connect("version.json").inputStream.bufferedReader().readText())
                if (json.getInt("code") > BuildConfig.VERSION_CODE) {
                    activity.runOnUiThread { if (!activity.isFinishing && !activity.isDestroyed) ask(activity, json) }
                }
            }.onFailure {
                checkedAt = -EVERY_MS // TV를 막 켜서 인터넷이 아직이면 다음에 화면이 뜰 때 다시 확인한다.
                EventLog.add(activity.applicationContext, "업데이트 확인 실패: $it")
            }
        }.start()
    }

    private fun ask(activity: Activity, json: JSONObject) {
        AlertDialog.Builder(activity).setTitle("새 버전 ${json.getString("name")}이 있습니다")
            .setMessage(json.optString("notes"))
            .setPositiveButton("업데이트") { _, _ -> download(activity.applicationContext, json.getString("apk")) }
            .setNegativeButton("나중에", null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus() // 리모컨으로 바로 누를 수 있게
    }

    private fun download(context: Context, apk: String) {
        Toast.makeText(context, "새 버전을 받는 중입니다…", Toast.LENGTH_LONG).show()
        Thread {
            runCatching {
                val installer = context.packageManager.packageInstaller
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                installer.openSession(installer.createSession(params)).use { session ->
                    connect(apk).inputStream.use { input ->
                        session.openWrite("apk", 0, -1).use { output ->
                            input.copyTo(output)
                            session.fsync(output)
                        }
                    }
                    // 설치 결과를 시스템이 채워 넣어야 하므로 MUTABLE이어야 한다.
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                    session.commit(PendingIntent.getBroadcast(context, 0, Intent(context, Result::class.java), flags).intentSender)
                }
            }.onFailure { failed(context, it.toString()) }
        }.start()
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

    class Result : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    @Suppress("DEPRECATION")
                    val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                PackageInstaller.STATUS_SUCCESS -> EventLog.add(context, "업데이트 완료")
                PackageInstaller.STATUS_FAILURE_ABORTED -> {}
                else -> failed(context, "$status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
            }
        }
    }
}
