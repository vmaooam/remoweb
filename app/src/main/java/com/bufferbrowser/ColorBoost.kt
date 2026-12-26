package com.bufferbrowser

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.RgbMatrix

/** 색감 단계. 0은 원본으로, 이때는 영상을 전혀 건드리지 않는다. */
object ColorBoost {
    /** gamma는 검정과 흰색을 그대로 두고 중간 밝기만 눌러 색을 깊게 한다. */
    private class Level(val label: String, val gamma: Float, val saturation: Float)

    private val LEVELS = listOf(
        Level("원본", 1f, 1f),
        Level("조금 진하게", 1.05f, 1.075f),
        Level("진하게", 1.1f, 1.15f),
        Level("꽤 진하게", 1.12f, 1.185f),
        Level("더 진하게", 1.14f, 1.22f),
    )

    private fun prefs(context: Context) = context.getSharedPreferences("tv", Context.MODE_PRIVATE)
    // 0.16에서 5단계로 늘리며 기본값이 바뀌어, 예전에 고른 값("colorLevel")은 쓰지 않는다.
    fun level(context: Context) = prefs(context).getInt("colorStep", 1)
    fun set(context: Context, level: Int) = prefs(context).edit().putInt("colorStep", level).apply()
    fun next(context: Context) = set(context, (level(context) + 1) % LEVELS.size)
    fun label(context: Context) = level(context).let { "색감 $it ${LEVELS[it].label}" }

    /** 웹페이지 영상용. 이미 열린 페이지에서 다시 실행하면 새로고침 없이 바뀌고, 안쪽 iframe에도 전달한다. */
    fun js(level: Int): String {
        val levels = LEVELS.joinToString(",") { "[${it.gamma},${it.saturation}]" }
        return """(function(){if(!window.__tvColor){var L=[$levels],now=0,s=document.createElement('style'),g=null;
function el(n,a,p){var e=document.createElementNS('http://www.w3.org/2000/svg',n);for(var k in a)e.setAttribute(k,a[k]);if(p)p.appendChild(e);return e}
function make(){g=el('svg',{width:0,height:0});g.style.cssText='position:absolute;width:0;height:0';
for(var i=1;i<L.length;i++){var f=el('filter',{id:'__tvc'+i,x:0,y:0,width:'100%',height:'100%','color-interpolation-filters':'sRGB'},g),
c=el('feComponentTransfer',{},f);['R','G','B'].forEach(function(n){el('feFunc'+n,{type:'gamma',exponent:L[i][0]},c)});
el('feColorMatrix',{type:'saturate',values:L[i][1]},f)}}
function draw(){s.textContent=now?'video{filter:url(#__tvc'+now+')!important}':'';if(now&&!g)make();
var r=document.head||document.documentElement;if(r&&!s.isConnected)r.appendChild(s);
if(g&&document.body&&!g.isConnected)document.body.appendChild(g)}
window.__tvColor=function(n){if(!(n in L))return;now=n;draw();
for(var i=0;i<window.frames.length;i++)window.frames[i].postMessage({__tvColor:n},'*')};
document.addEventListener('DOMContentLoaded',draw);
window.addEventListener('message',function(e){if(e.data&&e.data.__tvColor!==undefined&&e.source===window.parent&&window!==window.parent)window.__tvColor(e.data.__tvColor)})}
window.__tvColor($level)})();"""
    }

    /** 채도만 올리는 4x4 행렬. 행렬로는 검정과 흰색을 지키면서 중간만 누를 수 없다. OpenGL처럼 열 우선이다. */
    fun matrix(level: Int): FloatArray {
        val s = LEVELS[level].saturation
        val luma = floatArrayOf(0.213f, 0.715f, 0.072f)
        val m = FloatArray(16)
        for (col in 0..2) for (row in 0..2) m[col * 4 + row] = luma[col] * (1 - s) + if (row == col) s else 0f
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
