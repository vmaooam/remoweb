package com.bufferbrowser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

/** 페이지에서 찾은 영상을 기본 플레이어로 전체 화면 재생한다. */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private var player: ExoPlayer? = null
    private lateinit var view: PlayerView
    private lateinit var request: Request
    private lateinit var info: TextView
    private var decoder = ""
    private val hideInfo = Runnable { info.visibility = View.GONE }
    private val main = Handler(Looper.getMainLooper())
    private var retries = 0
    private var startedAt = 0L
    private var lastBuffered = -1L
    private var lastProgressMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = pending ?: return finish()
        val media = request.media
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = PlayerView(this).apply { setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS) }
        info = TextView(this).apply {
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xB0000000.toInt())
            setPadding(32, 16, 32, 16)
            visibility = View.GONE
        }
        setContentView(FrameLayout(this).apply {
            addView(view, -1, -1)
            addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { setMargins(48, 48, 48, 0) })
        })
        val source = OkHttpDataSource.Factory(http).setDefaultRequestProperties(media.headers)
        val p = ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source)).build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                if (player == null) return
                val http = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                // 색감 처리를 못 하는 TV라면 원본으로 되돌려 이어서 재생한다.
                if (error.errorCode in 7000..7999 && ColorBoost.level(this@PlayerActivity) > 0) {
                    log("색감 처리 실패 ${error.errorCodeName}")
                    ColorBoost.set(this@PlayerActivity, 0)
                    return restart()
                }
                val network = http == null && error.errorCode in 2000..2999
                log("오류 ${error.errorCodeName}${http?.let { " HTTP $it" } ?: ""}")
                if (network && retries++ < 3) {
                    main.postDelayed({ player?.prepare() }, 3_000)
                } else {
                    fail(if (http != null) "HTTP $http" else error.errorCodeName)
                }
            }

            override fun onRenderedFirstFrame() = log(videoInfo().replace("\n", " · "))

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retries = 0
                if (state == Player.STATE_BUFFERING) log("받는 중")
                if (state == Player.STATE_ENDED) {
                    clearResume()
                    finish()
                }
            }
        })
        p.addAnalyticsListener(object : AnalyticsListener {
            override fun onVideoDecoderInitialized(time: AnalyticsListener.EventTime, name: String, initializedMs: Long, durationMs: Long) {
                decoder = name
            }
        })
        val level = ColorBoost.level(this)
        if (level > 0) p.setVideoEffects(listOf(ColorBoost.effect(level)))
        val mime = when (media.kind) {
            MediaItemInfo.Kind.HLS -> MimeTypes.APPLICATION_M3U8
            MediaItemInfo.Kind.DASH -> MimeTypes.APPLICATION_MPD
            MediaItemInfo.Kind.FILE -> null
        }
        val item = MediaItem.Builder().setUri(media.url).setMimeType(mime).build()
        startedAt = request.positionMs
        if (startedAt > 0) p.setMediaItem(item, startedAt) else p.setMediaItem(item)
        p.prepare()
        p.play()
        view.player = p
        player = p
        if (savedInstanceState != null) showInfo()
        lastProgressMs = SystemClock.elapsedRealtime()
        main.postDelayed(stallCheck, 1_000)
        log("시작 ${EventLog.short(media.url)}")
        main.postDelayed(sample, SAMPLE_MS)
    }

    private val sample = object : Runnable {
        override fun run() {
            log("재생 중")
            main.postDelayed(this, SAMPLE_MS)
        }
    }

    private fun log(text: String) {
        val p = player
        EventLog.add(this, "[플레이어] $text · ${(p?.currentPosition ?: 0) / 1000}초, 버퍼 ${(p?.totalBufferedDuration ?: 0) / 1000}초 · ${EventLog.ram(this)}")
    }

    /** 오류 없이 계속 돌기만 하는 경우: 25초 동안 새로 받은 것이 없으면 끊긴 것으로 본다. */
    private val stallCheck = object : Runnable {
        override fun run() {
            val p = player ?: return
            val now = SystemClock.elapsedRealtime()
            if (p.playbackState != Player.STATE_BUFFERING || p.bufferedPosition != lastBuffered) {
                lastBuffered = p.bufferedPosition
                lastProgressMs = now
            }
            if (now - lastProgressMs > 25_000) fail("응답 없음") else main.postDelayed(this, 1_000)
        }
    }

    private fun fail(reason: String) {
        if (isFinishing) return
        saveResume()
        log("멈춤: $reason")
        val p = player
        val live = p?.isCurrentMediaItemLive == true
        val position = p?.currentPosition ?: 0
        setResult(
            RESULT_FAILED,
            Intent().putExtra("reason", "$reason · ${EventLog.ram(this)}").putExtra("url", request.media.url)
                .putExtra("position", if (live) 0 else position)
                .putExtra("played", position - startedAt > 10_000),
        )
        finish()
    }

    private fun videoInfo(): String {
        val f = player?.videoFormat ?: return "영상 정보 없음"
        return "${f.width}x${f.height} ${f.frameRate.toInt()}fps ${if (f.bitrate > 0) "${f.bitrate / 1000}kbps" else ""} ${f.codecs ?: f.sampleMimeType}\n" +
            "색: ${f.colorInfo?.toLogString() ?: "표시 없음"}\n디코더: $decoder\n${ColorBoost.label(this)}"
    }

    private fun showInfo() {
        info.text = videoInfo() + "\n\n▼ 색감 바꾸기"
        info.visibility = View.VISIBLE
        main.removeCallbacks(hideInfo)
        main.postDelayed(hideInfo, 8_000)
    }

    /** 색감은 재생을 시작할 때만 정할 수 있어, 보던 위치에서 다시 연다. */
    private fun restart() {
        val live = player?.isCurrentMediaItemLive == true
        pending = Request(request.page, request.media, if (live) 0 else player?.currentPosition ?: 0)
        recreate()
    }

    private fun saveResume() {
        val p = player ?: return
        if (p.isCurrentMediaItemLive || p.playbackState == Player.STATE_ENDED || p.currentPosition < 30_000) return
        getSharedPreferences("resume", MODE_PRIVATE).edit()
            .putString("page", request.page).putString("url", request.media.url).putLong("position", p.currentPosition).apply()
    }

    private fun clearResume() = getSharedPreferences("resume", MODE_PRIVATE).edit().clear().apply()

    // 확인: 재생/일시정지, 좌우: 10초 이동, 위: 영상 정보, 아래: 색감 바꾸기.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (VolumeKeys.handle(this, event)) return true
        val p = player ?: return super.dispatchKeyEvent(event)
        val action: () -> Unit = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                { if (event.repeatCount == 0) p.playWhenReady = !p.playWhenReady }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> p::play
            KeyEvent.KEYCODE_MEDIA_PAUSE -> p::pause
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> p::seekBack
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p::seekForward
            KeyEvent.KEYCODE_DPAD_UP -> ::showInfo
            KeyEvent.KEYCODE_DPAD_DOWN -> {
                {
                    // 처음 누르면 안내만 보이고, 안내가 떠 있을 때 누르면 바꾼다.
                    if (info.visibility != View.VISIBLE) showInfo()
                    else if (event.repeatCount == 0) {
                        ColorBoost.next(this)
                        restart()
                    }
                }
            }
            else -> return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            action()
            view.showController()
        }
        return true
    }

    override fun onStop() {
        super.onStop()
        saveResume()
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        val p = player
        player = null // 닫는 중에 나는 오류는 무시한다.
        p?.release()
        super.onDestroy()
    }

    /** TV 브라우저의 쿠키를 해당 도메인에만 보낸다. */
    private object BrowserCookies : CookieJar {
        override fun loadForRequest(url: HttpUrl): List<Cookie> =
            CookieManager.getInstance().getCookie(url.toString())
                ?.split(";")?.mapNotNull { Cookie.parse(url, it.trim()) }.orEmpty()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {}
    }

    companion object {
        private val http by lazy { OkHttpClient.Builder().cookieJar(BrowserCookies).build() }
        private var pending: Request? = null
        private const val SAMPLE_MS = 300_000L
        const val RESULT_FAILED = RESULT_FIRST_USER

        /** 결과로 [RESULT_FAILED]가 오면 영상 주소를 새로 받아야 한다. position을 안 주면 마지막 본 곳부터 연다. */
        fun open(activity: Activity, page: String, media: MediaItemInfo, positionMs: Long? = null) {
            val saved = activity.getSharedPreferences("resume", MODE_PRIVATE)
            val resume = if (saved.getString("page", null) == page && MediaDetector.sameVideo(saved.getString("url", "")!!, media.url)) {
                saved.getLong("position", 0)
            } else 0
            pending = Request(page, media, positionMs ?: resume)
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(activity, PlayerActivity::class.java), 1)
        }
    }

    private class Request(val page: String, val media: MediaItemInfo, val positionMs: Long)
}
