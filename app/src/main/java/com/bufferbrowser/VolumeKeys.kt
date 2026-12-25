package com.bufferbrowser

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent

/** 음량 키를 받자마자 처리한다. 웹 화면을 거쳐 시스템으로 넘어가면 영상 재생 중에 반응이 늦다. */
object VolumeKeys {
    fun handle(context: Context, event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> AudioManager.ADJUST_RAISE
            KeyEvent.KEYCODE_VOLUME_DOWN -> AudioManager.ADJUST_LOWER
            KeyEvent.KEYCODE_VOLUME_MUTE -> AudioManager.ADJUST_TOGGLE_MUTE
            else -> return false
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        if (event.repeatCount > 0 && direction == AudioManager.ADJUST_TOGGLE_MUTE) return true
        context.getSystemService(AudioManager::class.java)
            .adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
        if (event.repeatCount == 0) EventLog.add(context, "음량 키 · 앱까지 ${SystemClock.uptimeMillis() - event.eventTime}ms")
        return true
    }
}
