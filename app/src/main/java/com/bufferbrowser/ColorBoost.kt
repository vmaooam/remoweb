package com.bufferbrowser

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix

/** 색감 단계. 0은 원본으로, 이때는 영상을 전혀 건드리지 않는다. */
object ColorBoost {
    private class Level(val label: String, val contrast: Float, val saturation: Float, val brightness: Float)

    private val LEVELS = listOf(
        Level("원본", 1f, 1f, 1f),
        Level("진하게", 1.08f, 1.15f, 0.96f),
        Level("더 진하게", 1.1f, 1.22f, 0.95f),
    )

    private fun prefs(context: Context) = context.getSharedPreferences("tv", Context.MODE_PRIVATE)
    fun level(context: Context) = prefs(context).getInt("color", 0)
    fun set(context: Context, level: Int) = prefs(context).edit().putInt("color", level).apply()
    fun next(context: Context) = set(context, (level(context) + 1) % LEVELS.size)
    fun label(context: Context) = "색감 ${LEVELS[level(context)].label}"

    /** 웹페이지 영상용. 이미 열린 페이지에서 다시 실행하면 새로고침 없이 바뀌고, 안쪽 iframe에도 전달한다. */
    fun js(level: Int): String {
        val filters = LEVELS.joinToString(",") {
            if (it.label == "원본") "''" else "'contrast(${it.contrast}) saturate(${it.saturation}) brightness(${it.brightness})'"
        }
        return """(function(){if(!window.__tvColor){var F=[$filters],now=0,s=document.createElement('style');
function draw(){s.textContent=F[now]?'video{filter:'+F[now]+'!important}':'';
var r=document.head||document.documentElement;if(r&&!s.isConnected)r.appendChild(s)}
window.__tvColor=function(n){if(!(n in F))return;now=n;draw();
for(var i=0;i<window.frames.length;i++)window.frames[i].postMessage({__tvColor:n},'*')};
document.addEventListener('DOMContentLoaded',draw);
window.addEventListener('message',function(e){if(e.data&&e.data.__tvColor!==undefined&&e.source===window.parent&&window!==window.parent)window.__tvColor(e.data.__tvColor)})}
window.__tvColor($level)})();"""
    }

    /** CSS 필터와 같은 순서(대비 → 채도 → 밝기)를 합친 4x4 행렬. OpenGL처럼 열 우선이다. */
    fun matrix(level: Int): FloatArray {
        val l = LEVELS[level]
        val k = l.brightness * l.contrast
        val s = l.saturation
        val luma = floatArrayOf(0.213f, 0.715f, 0.072f)
        val m = FloatArray(16)
        for (col in 0..2) for (row in 0..2) m[col * 4 + row] = k * (luma[col] * (1 - s) + if (row == col) s else 0f)
        for (row in 0..2) m[12 + row] = l.brightness * (1 - l.contrast) / 2
        m[15] = 1f
        return m
    }

    /** TV 플레이어용. HDR 영상은 값의 뜻이 달라 그대로 둔다. */
    @OptIn(UnstableApi::class)
    fun effect(level: Int): RgbMatrix {
        val sdr = matrix(level)
        val identity = matrix(0)
        return RgbMatrix { _, useHdr -> if (useHdr) identity else sdr }
    }
}
