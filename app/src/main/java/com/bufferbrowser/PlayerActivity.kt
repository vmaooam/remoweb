package com.bufferbrowser

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.WindowManager
import android.webkit.CookieManager
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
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
        setContentView(view)
        val source = OkHttpDataSource.Factory(http).setDefaultRequestProperties(media.headers)
        val p = ExoPlayer.Builder(this).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setMediaSourceFactory(DefaultMediaSourceFactory(source)).build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                val http = generateSequence<Throwable>(error) { it.cause }
                    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
                val network = http == null && error.errorCode in 2000..2999
                log("오류 ${error.errorCodeName}${http?.let { " HTTP $it" } ?: ""}")
                if (network && retries++ < 3) {
                    main.postDelayed({ player?.prepare() }, 3_000)
                } else {
                    fail(if (http != null) "HTTP $http" else error.errorCodeName)
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) retries = 0
                if (state == Player.STATE_BUFFERING) log("받는 중")
                if (state == Player.STATE_ENDED) {
                    clearResume()
                    finish()
                }
            }
        })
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

    private fun saveResume() {
        val p = player ?: return
        if (p.isCurrentMediaItemLive || p.playbackState == Player.STATE_ENDED || p.currentPosition < 30_000) return
        getSharedPreferences("resume", MODE_PRIVATE).edit()
            .putString("page", request.page).putString("url", request.media.url).putLong("position", p.currentPosition).apply()
    }

    private fun clearResume() = getSharedPreferences("resume", MODE_PRIVATE).edit().clear().apply()

    // 확인: 재생/일시정지, 좌우: 10초 이동, 위아래: 진행 표시만 보기.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val p = player ?: return super.dispatchKeyEvent(event)
        val action: () -> Unit = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                { if (event.repeatCount == 0) p.playWhenReady = !p.playWhenReady }
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> p::play
            KeyEvent.KEYCODE_MEDIA_PAUSE -> p::pause
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> p::seekBack
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> p::seekForward
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { {} }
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
        finish()
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        player?.release()
        player = null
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
