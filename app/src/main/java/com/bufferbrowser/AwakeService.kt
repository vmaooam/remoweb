package com.bufferbrowser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import android.os.SystemClock

/** 화면이 꺼져도 TV가 잠들지 않게 붙잡는다. 잠든 TV는 순정이 아닌 블루투스 리모컨으로 안 켜질 수 있다. */
class AwakeService : Service() {
    private lateinit var lock: PowerManager.WakeLock
    private var offAt = 0L
    private var awakeAt = 0L

    /** 정말 안 잠들었는지 로그로 확인한다. uptimeMillis는 잠든 동안 멈춘다. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                offAt = SystemClock.elapsedRealtime()
                awakeAt = SystemClock.uptimeMillis()
            } else if (offAt != 0L) {
                val off = SystemClock.elapsedRealtime() - offAt
                val slept = off - (SystemClock.uptimeMillis() - awakeAt)
                EventLog.add(context, "TV 화면 켜짐 · 꺼져 있던 시간 ${off / 1000}초 · 그중 잠든 시간 ${slept / 1000}초")
                offAt = 0
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("awake", "잠들지 않기", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "awake").setSmallIcon(R.drawable.icon).setContentTitle("TV가 잠들지 않게 하는 중").build())
        lock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "remoweb:awake").apply { acquire() }
        registerReceiver(screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_SCREEN_ON) })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        unregisterReceiver(screen)
        lock.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent) = null
}
