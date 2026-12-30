package com.bufferbrowser

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import kotlin.math.abs

/** TV용 브라우저. 영상이 감지되면 "TV 플레이어로 보기" 버튼을 띄운다. */
class BrowserActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var page: FrameLayout
    private lateinit var web: WebView
    private lateinit var bar: View
    private lateinit var address: EditText
    private lateinit var pinText: TextView
    private lateinit var playButton: Button
    private lateinit var cursor: CursorView
    private lateinit var hint: TextView
    private val hideHint = Runnable { hint.visibility = View.GONE }
    private val videoKeys by lazy { assets.open("video_keys.js").bufferedReader().readText() }
    private var fullscreen: View? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    private val detector = MediaDetector()
    private var recovery: Runnable? = null
    private var refusedAt = 0L
    private var refused = 0
    private var near: JSONObject? = null
    private var nearUntil = 0L
    private var going = false
    private var goCount = 0
    private var recovered = false
    @Volatile private var adblock = true
    private var adblockHandler: ScriptHandler? = null
    /** 광고로 판정했던 그림들. 이 TV에만 저장한다. */
    @Volatile private var adImages: Set<String> = emptySet()
    private var colorHandler: ScriptHandler? = null
    private var fullscreenEndedAt = -10_000L
    private var fullscreenAskedAt = 0L
    private var holdSeek = 0
    private var position: Pair<Double, Double>? = null
    private val adblockJs by lazy { assets.open("adblock.js").bufferedReader().readText() }
    private val nearJs by lazy { assets.open("near.js").bufferedReader().readText() }
    private val editJs by lazy { assets.open("edit.js").bufferedReader().readText() }
    private val playingJs by lazy { assets.open("playing.js").bufferedReader().readText() }
    private var server: PageServer? = null
    private val prefs by lazy { getSharedPreferences("tv", MODE_PRIVATE) }
    private val nsd by lazy { getSystemService(NsdManager::class.java) }

    private var registration: NsdManager.RegistrationListener? = null

    private class Registration : NsdManager.RegistrationListener {
        override fun onServiceRegistered(info: NsdServiceInfo) {}
        override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {}
        override fun onServiceUnregistered(info: NsdServiceInfo) {}
        override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        address = EditText(this).apply {
            hint = "주소 또는 검색어"
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO
            setOnEditorActionListener { _, _, _ ->
                open(text.toString())
                true
            }
        }
        pinText = TextView(this).apply { textSize = 14f; setPadding(24, 0, 24, 0) }
        adblock = prefs.getBoolean("adblock", true)
        adImages = prefs.getString("adImages", null)?.lines()?.toSet().orEmpty()
        bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFEEEEEE.toInt())
            addView(Button(context).apply { text = "◀"; setOnClickListener { if (web.canGoBack()) web.goBack() } })
            addView(Button(context).apply { text = "⟳"; setOnClickListener { web.reload() } })
            addView(address, LinearLayout.LayoutParams(0, -2, 1f))
            addView(pinText)
            addView(Button(context).apply { text = "⚙"; textSize = 20f; contentDescription = "설정"; setOnClickListener { showSettings() } })
        }
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.allowFileAccess = false
            webViewClient = Client()
            webChromeClient = Chrome()
        }
        // 다른 사이트의 iframe에 든 영상도 조작하려면 모든 프레임에 넣어야 한다.
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(web, videoKeys, setOf("*"))
            WebViewCompat.addDocumentStartJavaScript(web, editJs, setOf("*"))
            WebViewCompat.addDocumentStartJavaScript(web, nearJs, setOf("*"))
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(web, "tvAds", setOf("*")) { _, message, _, _, _ -> message.data?.let(::rememberAd) }
            keepScreenOn()
            WebViewCompat.addWebMessageListener(web, "tvPlaying", setOf("*")) { _, message, _, _, _ ->
                val text = message.data.orEmpty()
                if (text.startsWith("영상 재생")) {
                    going = false // 페이지는 그대로 두고 영상만 바꾸는 사이트도 있다.
                    return@addWebMessageListener log(text.take(300).replace('\n', ' '))
                }
                if (text.startsWith("막힌 곳")) {
                    log(text.take(100))
                    refused = 0
                    if ("못" in text) renew() else showHint("막힌 곳을 조금 건너뜁니다…", 8_000)
                    return@addWebMessageListener
                }
                val times = text.split(' ').mapNotNull { it.toDoubleOrNull() }
                when (times.size) {
                    0 -> keepScreenOn()
                    2 -> position = times[0] to times[1]
                    3 -> showPaused(times[0], times[1], times[2])
                }
            }
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(web, playingJs, setOf("*"))
            }
        }
        applyAdblock()
        applyColor()
        playButton = Button(this).apply {
            text = "▶ TV 플레이어로 보기"
            textSize = 20f
            visibility = View.GONE
            setOnClickListener { play() }
        }
        page = FrameLayout(this).apply {
            addView(web, -1, -1)
            addView(bar, -1, -2)
            addView(playButton, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, 48, 48) })
        }
        cursor = CursorView(this, page, { dx, dy ->
            if (web.canScrollHorizontally(dx)) web.scrollBy(dx * 80, 0)
            if (web.canScrollVertically(dy)) web.scrollBy(0, dy * 80)
        }, { y ->
            // 커서가 맨 위에 닿으면 주소줄을 보이고, 주소줄을 벗어나면 숨긴다.
            if (y <= 0f) bar.visibility = View.VISIBLE
            else if (y > bar.height && paired()) bar.visibility = View.GONE
        }, ::videoFullscreen, { x, y ->
            val onAddress = bar.isShown && y < bar.bottom && x.toInt() in address.left..address.right
            // 페이지가 누른 것을 처리할 때까지 기다린다.
            web.postDelayed({
                if (onAddress) showKeyboard(address)
                else web.evaluateJavascript("window.__tvEdit&&__tvEdit()") { field ->
                    if (isFinishing) return@evaluateJavascript
                    if (field.startsWith("{")) askText(JSONObject(field))
                    // iframe 안의 입력칸은 페이지에 바로 쓴다.
                    else if (web.hitTestResult.type == WebView.HitTestResult.EDIT_TEXT_TYPE) showKeyboard(web)
                }
            }, 500)
        })
        hint = TextView(this).apply {
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xB0000000.toInt())
            setPadding(32, 16, 32, 16)
            visibility = View.GONE
        }
        root = FrameLayout(this).apply {
            addView(page, -1, -1)
            addView(cursor, -1, -1)
            addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = 64 })
        }
        setContentView(root)
        EventLog.add(this, "앱 시작 ${BuildConfig.VERSION_NAME} · ${Build.MODEL} Android ${Build.VERSION.RELEASE} · WebView ${WebViewCompat.getCurrentWebViewPackage(this)?.versionName} · ${EventLog.ram(this)}")
        open(prefs.getString("last", null) ?: SAMPLE)
        // 연결 번호가 주소줄에 있으므로 태블릿을 연결하기 전에는 보이게 둔다.
        if (!paired()) bar.visibility = View.VISIBLE
    }

    /** TV를 꺼도 블루투스 리모컨 신호를 받게 하는 별도 앱. 리모웹을 끄거나 업데이트해도 계속 돌아야 해서 나눴다. */
    private fun awakeInstalled() = packageManager.getLaunchIntentForPackage(Updater.AWAKE) != null

    /** 막힌 곳에서 몇 초 건너뛸지. 0이면 건너뛰지 않고 바로 새로고침한다. */
    private fun skipSeconds() = if (prefs.getBoolean("skipOn", true)) prefs.getInt("skipSeconds", 6) else 0

    private fun showSettings() {
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 24, 48, 0) }
        val labels = mutableListOf<() -> Unit>()
        fun row(label: () -> String, enabled: () -> Boolean = { true }, action: () -> Unit) = rows.addView(Button(this).apply {
            // 멀리서도 지금 고른 줄이 보이게 한다.
            backgroundTintList = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(0xFF82B1FF.toInt(), 0xFFE0E0E0.toInt()))
            labels += { text = label(); isEnabled = enabled() }
            setOnClickListener { action(); labels.forEach { it() } }
        }, -1, -2)
        row({ if (adblock) "광고 차단 켬" else "광고 차단 끔" }) {
            adblock = !adblock
            // 잘못 막은 그림이 있을 수 있으니 끄면 기억한 광고도 잊는다.
            if (!adblock) adImages = emptySet()
            prefs.edit().putBoolean("adblock", adblock).putString("adImages", adImages.joinToString("\n")).apply()
            applyAdblock()
            web.reload()
        }
        row({ ColorBoost.label(this) }) {
            ColorBoost.next(this)
            applyColor()
        }
        row({ if (skipSeconds() > 0) "영상이 막히면 건너뛰기 켬" else "영상이 막히면 건너뛰기 끔 (바로 새로고침)" }) {
            prefs.edit().putBoolean("skipOn", skipSeconds() == 0).apply()
        }
        row({ "건너뛰는 시간 ${prefs.getInt("skipSeconds", 6)}초" }, { skipSeconds() > 0 }) {
            prefs.edit().putInt("skipSeconds", SKIPS[(SKIPS.indexOf(skipSeconds()) + 1) % SKIPS.size]).apply()
        }
        if (!awakeInstalled()) row({ "잠들지 않기 설치" }) { Updater.installAwake(this) }
        labels.forEach { it() }
        AlertDialog.Builder(this).setTitle("설정").setView(rows).setPositiveButton("닫기", null).show()
        rows.getChildAt(0).requestFocus()
    }

    private fun applyAdblock() {
        adblockHandler?.remove()
        adblockHandler = null
        if (adblock && WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            adblockHandler = WebViewCompat.addDocumentStartJavaScript(web, adblockJs, setOf("*"))
        }
    }

    private fun rememberAd(url: String) {
        val key = AdBlock.imageKey(url)
        if (!adblock || key in adImages || key.length > 500 || '\n' in key) return
        adImages = (adImages + key).toList().takeLast(500).toSet()
        prefs.edit().putString("adImages", adImages.joinToString("\n")).apply()
        log("광고 그림 기억 ${EventLog.short(url)}")
    }

    /** 영상이 재생되는 동안만 화면을 켜 두고, 멈추거나 끝난 지 한참 지나면 TV의 절전 설정에 맡긴다. */
    private val allowSleep = Runnable {
        log("영상 없음 · 화면 꺼짐 허용")
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun keepScreenOn() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        web.removeCallbacks(allowSleep)
        web.postDelayed(allowSleep, SLEEP_MS)
    }

    private fun applyColor() {
        colorHandler?.remove()
        colorHandler = null
        val js = ColorBoost.js(ColorBoost.level(this))
        web.evaluateJavascript(js, null)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            colorHandler = WebViewCompat.addDocumentStartJavaScript(web, js, setOf("*"))
        }
    }

    /** 입력창을 누르면 키보드를 직접 부른다. TV에 따라 저절로 뜨지 않는다. */
    private fun showKeyboard(view: View) {
        view.requestFocus()
        val shown = getSystemService(InputMethodManager::class.java).showSoftInput(view, 0)
        val ime = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        log("키보드 ${if (view === web) "웹" else if (view === address) "주소줄" else "입력창"} · 요청 $shown · 자판 ${resources.configuration.keyboard} · ${ime?.substringBefore('/')}")
    }

    /** 페이지의 입력칸 대신 앱의 입력창에서 글을 받아 넣는다. */
    private fun askText(field: JSONObject) {
        val search = field.getBoolean("search")
        val input = EditText(this).apply {
            isSingleLine = true
            inputType = InputType.TYPE_CLASS_TEXT or when (field.getString("type")) {
                "password" -> InputType.TYPE_TEXT_VARIATION_PASSWORD
                "email" -> InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                "url" -> InputType.TYPE_TEXT_VARIATION_URI
                else -> 0
            }
            imeOptions = if (search) EditorInfo.IME_ACTION_SEARCH else EditorInfo.IME_ACTION_DONE
            hint = field.getString("hint")
            setText(field.getString("text"))
            selectAll()
        }
        fun done() = web.evaluateJavascript("window.__tvType&&__tvType(${JSONObject.quote(input.text.toString())})", null)
        val dialog = AlertDialog.Builder(this).setTitle(if (search) "검색" else "입력").setView(input)
            .setPositiveButton(if (search) "검색" else "확인") { _, _ -> done() }
            .setNegativeButton("취소", null).show()
        input.setOnEditorActionListener { _, _, _ ->
            dialog.dismiss()
            done()
            true
        }
        // 창이 선택되기 전에 부르면 TV가 거절한다.
        input.viewTreeObserver.addOnWindowFocusChangeListener { focused -> if (focused) input.post { showKeyboard(input) } }
    }

    private fun paired() = prefs.getStringSet("tokens", emptySet())!!.isNotEmpty()

    private fun open(text: String) {
        web.removeCallbacks(recovery)
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
        address.clearFocus()
        web.requestFocus()
        bar.visibility = View.GONE
        web.loadUrl(toUrl(text.trim()))
    }

    private fun showPlayButton() {
        val show = fullscreen == null && detector.items().isNotEmpty()
        playButton.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun play() {
        web.removeCallbacks(recovery)
        web.evaluateJavascript(PAUSE, null)
        val items = detector.items()
        if (items.size <= 1) {
            items.firstOrNull()?.let { PlayerActivity.open(this, web.url.orEmpty(), it) }
            return
        }
        AlertDialog.Builder(this).setTitle("어떤 영상을 볼까요?")
            .setItems(items.map { it.url.substringBefore('?').takeLast(70) }.toTypedArray()) { _, i -> PlayerActivity.open(this, web.url.orEmpty(), items[i]) }
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        applyColor() // 플레이어에서 색감을 바꿨을 수 있다.
        if (resultCode != PlayerActivity.RESULT_FAILED || data == null) {
            recovered = false
            return
        }
        val reason = data.getStringExtra("reason").orEmpty()
        // 새로 받은 주소로도 재생하지 못했으면 되풀이하지 않는다.
        if (recovered && !data.getBooleanExtra("played", false)) return showFailure(reason)
        recovered = true
        recover(data.getStringExtra("url").orEmpty(), data.getLongExtra("position", 0), reason)
    }

    /** 영상 주소가 만료됐을 때: 페이지를 새로 열어 같은 영상을 찾고 보던 곳부터 잇는다. */
    private fun recover(oldUrl: String, position: Long, reason: String) {
        showHint("영상이 끊겨 주소를 새로 받는 중… ($reason)", 45_000)
        web.reload()
        web.removeCallbacks(recovery)
        var seconds = 0
        val check = object : Runnable {
            override fun run() {
                seconds++
                val items = detector.items()
                val found = items.firstOrNull { MediaDetector.sameVideo(it.url, oldUrl) }
                    ?: items.singleOrNull()?.takeIf { seconds >= 10 }
                when {
                    found != null -> {
                        hint.visibility = View.GONE
                        web.evaluateJavascript(PAUSE, null)
                        PlayerActivity.open(this@BrowserActivity, web.url.orEmpty(), found, position)
                    }
                    seconds >= 40 -> showFailure(reason)
                    else -> {
                        // 재생을 눌러야 주소가 나오는 사이트를 위해 한 번 재생해 본다.
                        if (seconds == 12) web.evaluateJavascript("$videoKeys;__tvVideo('toggle')", null)
                        web.postDelayed(this, 1_000)
                    }
                }
            }
        }
        recovery = check
        // 새 페이지 요청이 나가면서 이전 목록이 지워질 시간을 준다.
        detector.clear()
        web.postDelayed(check, 1_000)
    }

    private val sample = object : Runnable {
        override fun run() {
            log(EventLog.ram(this@BrowserActivity) + if (fullscreen != null) " · 전체화면" else "")
            web.postDelayed(this, SAMPLE_MS)
        }
    }

    private fun log(text: String) = EventLog.add(this, "[웹] $text")

    private fun showFailure(reason: String) {
        recovered = false
        hint.visibility = View.GONE
        AlertDialog.Builder(this).setTitle("영상을 재생하지 못했습니다")
            .setMessage("오류: $reason\n\n태블릿에서 페이지를 다시 보내 주세요.")
            .setPositiveButton("확인", null).show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        restoreFullscreen = false // 사용자가 조작하면 자동 복귀를 그만둔다.
        // 웹 엔진이 먼저 받으면 길게 누르는 동안 전체화면이 풀린다.
        if (fullscreen != null && event.keyCode == KeyEvent.KEYCODE_BACK) return event.dispatch(this, window.decorView.keyDispatcherState, this)
        // 주소를 입력하는 동안에는 방향키를 TV 키보드가 쓴다.
        if (!address.hasFocus()) {
            if (event.keyCode == KeyEvent.KEYCODE_DPAD_CENTER || event.keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.action == KeyEvent.ACTION_UP) web.removeCallbacks(askReload)
                else if (event.repeatCount == 0) web.postDelayed(askReload, 2_500)
            }
            // 전체화면에서는 영상 조작이 기본이고, 위 키로 커서를 부른 동안에만 마우스가 된다.
            if (fullscreen != null && cursor.visibility != View.VISIBLE && videoKey(event)) return true
            if (cursor.onKey(event)) return true
            if (event.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE && detector.items().isNotEmpty()) {
                if (event.action == KeyEvent.ACTION_UP) play()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** 확인을 2.5초 누르고 있으면 페이지를 새로 열지 묻는다. 영상이 멈춘 채 돌아오지 않을 때 쓴다. */
    private val askReload = Runnable {
        val full = fullscreen != null
        // 누르기 시작할 때 재생/일시정지가 바뀌었으므로 되돌린다.
        if (full && cursor.visibility != View.VISIBLE) web.evaluateJavascript("$videoKeys;__tvVideo('toggle')", null)
        position = null
        web.evaluateJavascript("$videoKeys;__tvVideo('where')", null)
        AlertDialog.Builder(this).setTitle("새로고침하시겠습니까?")
            .setPositiveButton("예") { _, _ ->
                log("직접 새로고침")
                restoreFullscreen = full
                web.reload()
                reloadedAt = position?.first ?: 0.0
                if (skipSeconds() > 0) unstick(4)
                showHint("다시 불러오는 중…", 6_000)
            }
            .setNegativeButton("아니오", null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus()
    }

    private var unstickNext: Runnable? = null
    private var stuckTicks = 0
    private var reloadedAt = 0.0

    /** 서버가 어떤 조각만 못 주면 새로고침해도 같은 곳에서 다시 막힌다. 지켜보다가 멈추면 먼저 조금 앞으로 넘기고,
     *  그래도 안 되면 새로고침한다. ticks는 몇 번(2초마다) 멈춰 있으면 넘길지다. */
    private fun unstick(ticks: Int) {
        web.removeCallbacks(unstickNext)
        stuckTicks = ticks
        var left = 45
        var still = 0
        var last = position
        val watch = object : Runnable {
            override fun run() {
                still = if (position == last) still + 1 else 0
                last = position
                // 플레이어가 포기하고 영상을 치웠거나 멈춰 둔 경우다.
                if (refused >= 10 && still >= 4 && renew()) return
                web.evaluateJavascript("if(window.__tvVideo){__tvVideo({unstick:$stuckTicks,from:$reloadedAt,skip:${skipSeconds()}});__tvVideo('where')}", null)
                if (--left > 0) web.postDelayed(this, 2_000) else unstickNext = null
            }
        }
        unstickNext = watch
        web.postDelayed(watch, 2_000)
    }

    /** 없어진 영상이면 되풀이하지 않게 5분에 한 번만 한다. */
    private fun renew(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - renewedAt < 5 * 60_000) return false
        renewedAt = now
        refused = 0
        reloadedAt = if (unstickNext != null) position?.first ?: 0.0 else 0.0
        log("재생이 막힘 · 새로고침")
        restoreFullscreen = fullscreen != null
        web.reload()
        showHint("영상이 막혀 다시 불러오는 중…", 6_000)
        unstick(4)
        return true
    }

    /** ▼를 누르면 이전화/다음화를 고르는 상태가 된다. 5초 안에 ◀ ▶를 누르면 넘길지 묻는다. */
    private fun chooseNear() {
        web.evaluateJavascript("$nearJs;__tvNearAsk()", null)
        readNear(10)
    }

    /** iframe 안의 플레이어는 TV가 바쁘면 늦게 대답하므로 찾을 때까지 3초쯤 다시 본다. */
    private fun readNear(tries: Int) {
        web.postDelayed({
            web.evaluateJavascript("__tvNear()") { if (tries > 1 && "true" !in it) readNear(tries - 1) else showNear(it) }
        }, 300)
    }

    private fun showNear(result: String) {
        val found = runCatching { JSONObject(result) }.getOrNull() ?: return
        val prev = found.getBoolean("prev")
        val next = found.getBoolean("next")
        if (!prev && !next) {
            log("이전화·다음화 못 찾음 · ${found.optString("seen")}")
            showHint("이 페이지에서 이전화·다음화를 찾지 못했어요", 3_000)
            return
        }
        near = found
        nearUntil = SystemClock.elapsedRealtime() + 5_000
        showHint("${if (prev) "◀ 이전화" else "이전화 없음"}    |    ${if (next) "다음화 ▶" else "다음화 없음"}", 5_000)
    }

    private fun askNear(direction: Int) {
        nearUntil = 0
        hint.visibility = View.GONE
        val (side, label) = if (direction < 0) "prev" to "이전화" else "next" to "다음화"
        if (near?.optBoolean(side) != true) return showHint("$label 없음", 2_000)
        AlertDialog.Builder(this).setTitle("${label}로 넘기시겠습니까?")
            .setPositiveButton("예") { _, _ -> goNear(side, label) }
            .setNegativeButton("아니오", null).show()
            .getButton(AlertDialog.BUTTON_POSITIVE).requestFocus()
    }

    private fun goNear(side: String, label: String) {
        restoreFullscreen = true // 새 페이지가 열리면 전체화면으로 이어 본다.
        val count = ++goCount // 같은 기록은 한 번만 남으므로 번호를 붙인다.
        web.evaluateJavascript("$nearJs;__tvGo('$side')") { log("${label}로 넘김 #$count · ${it.trim('"')} · 지금 ${EventLog.short(web.url.orEmpty())}") }
        showHint("$label 여는 중…", 6_000)
        going = true
        web.postDelayed({
            if (going) web.evaluateJavascript("__tvGo('$side', true)") { opened ->
                log("$label 버튼이 안 들음 #$count · ${if (opened == "true") "주소로 이동" else "주소 없음"} · ${near?.optString("seen")}")
                if (opened != "true") showHint("$label 버튼이 듣지 않아요", 3_000)
            }
        }, 3_000)
    }

    /** 좌우를 누르고 있으면 갈 곳만 점점 빠르게 보여주고, 손을 떼면 한 번에 옮긴다. */
    private fun holdKey(event: KeyEvent, direction: Int): Boolean {
        if (event.action == KeyEvent.ACTION_UP) {
            if (holdSeek != 0) web.evaluateJavascript("$videoKeys;__tvVideo($holdSeek)", null)
            holdSeek = 0
            return true
        }
        if (event.repeatCount == 0) {
            holdSeek = 0
            return false // 짧게 누른 것은 10초 이동이다.
        }
        if (holdSeek == 0) {
            position = null
            web.evaluateJavascript("$videoKeys;__tvVideo('where')", null)
        }
        holdSeek = direction * holdSeconds(event.eventTime - event.downTime)
        val arrow = if (direction < 0) "◀◀" else "▶▶"
        val (now, end) = position ?: (0.0 to 0.0)
        val target = if (end > 0) "${clock((now + holdSeek).coerceIn(0.0, end))} / ${clock(end)}" else clock(abs(holdSeek).toDouble())
        showHint("$arrow  $target", 1_500)
        return true
    }

    private fun videoKey(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) chooseNear()
            return true
        }
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> 1
            else -> 0
        }
        if (direction != 0 && SystemClock.elapsedRealtime() < nearUntil) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) askNear(direction)
            return true
        }
        nearUntil = 0
        if (direction != 0 && holdKey(event, direction)) return true
        val (command, label) = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> "-10" to "◀◀ 10초"
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> "10" to "10초 ▶▶"
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "'toggle'" to "재생 / 일시정지"
            else -> return false
        }
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            web.evaluateJavascript("$videoKeys;__tvVideo($command)", null)
            showHint(label, 1_000)
        }
        return true
    }

    /** 웹 엔진이 죽어 페이지를 다시 연 뒤, 보던 전체화면으로 돌아간다. 영상이 뜰 때까지 몇 번 시도한다. */
    private fun returnToFullscreen(tries: Int) {
        if (!restoreFullscreen || isDestroyed) return
        if (fullscreen != null || tries == 0) {
            restoreFullscreen = false
            return
        }
        videoFullscreen()
        web.postDelayed({ returnToFullscreen(tries - 1) }, 4_000)
    }

    private fun videoFullscreen() {
        if (fullscreen != null) return
        // 페이지가 바쁘면 몇 초 걸리므로 누르자마자 알린다.
        fullscreenAskedAt = SystemClock.elapsedRealtime()
        showHint("전체화면으로 바꾸는 중…", 6_000)
        // 웹은 사용자가 방금 키를 눌렀을 때만 전체화면을 허용하므로, 페이지에 영향 없는 키를 먼저 보낸다.
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            web.dispatchKeyEvent(KeyEvent(action, KeyEvent.KEYCODE_INSERT))
        }
        web.postDelayed({ web.evaluateJavascript("$videoKeys;__tvFullscreen()") { if (it == "false") hint.visibility = View.GONE } }, 100)
    }

    /** 페이지가 전체화면이 된 것을 확인하고, 그 화면이 그려질 때까지 기다렸다가 안내한다. */
    private fun awaitFullscreen(view: View, begin: Long) {
        if (fullscreen !== view || isDestroyed) return
        web.evaluateJavascript("!!document.fullscreenElement") { done ->
            if (done != "true") {
                web.postDelayed({ awaitFullscreen(view, begin) }, 100)
                return@evaluateJavascript
            }
            web.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(id: Long) {
                    if (fullscreen !== view) return
                    log("전체화면 ${SystemClock.elapsedRealtime() - begin}ms")
                    showHint("◀ ▶ 10초 이동    확인 재생/정지    ▲ 마우스    ▼ 이전화/다음화", 4_000)
                }
            })
        }
    }

    /** 멈춰 둔 동안 얼마나 받아 두었는지 보여준다. */
    private fun showPaused(now: Double, end: Double, ahead: Double) {
        if (fullscreen == null || holdSeek != 0) return
        showHint("❚❚  ${clock(now)} / ${clock(end)}    앞으로 ${clock(ahead)} 받아 둠", 3_000)
        log("멈춤 · 받아 둔 영상 ${ahead.toInt() / 30 * 30}초 이상") // 같은 기록은 한 번만 남는다.
    }

    private fun showHint(text: String, ms: Long) {
        hint.text = text
        hint.visibility = View.VISIBLE
        hint.removeCallbacks(hideHint)
        hint.postDelayed(hideHint, ms)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            fullscreen != null -> fullscreenCallback?.onCustomViewHidden()
            address.hasFocus() -> { address.clearFocus(); web.requestFocus() }
            web.canGoBack() -> web.goBack()
            else -> askExit()
        }
    }

    /** 뒤로를 길게 누르면 어느 페이지에서든 종료할지 묻는다. */
    override fun onKeyLongPress(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyLongPress(keyCode, event)
        askExit()
        return true
    }

    private fun askExit() {
        AlertDialog.Builder(this).setTitle("리모웹을 종료하시겠습니까?")
            .setPositiveButton("예") { _, _ -> finish() }
            .setNegativeButton("아니오", null).show()
            .getButton(AlertDialog.BUTTON_NEGATIVE).requestFocus() // 뒤로를 연달아 누르다 꺼지지 않게
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    // 화면이 보이는 동안에만 태블릿이 보내는 주소를 받는다.
    override fun onStart() {
        super.onStart()
        Updater.check(this)
        // 메모리 정리 앱 등이 강제 종료했으면 다시 깨운다. 사용자가 꺼 뒀으면 그 앱이 알아서 무시한다.
        sendBroadcast(Intent().setClassName(Updater.AWAKE, "${Updater.AWAKE}.StartReceiver").addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES))
        web.postDelayed(sample, SAMPLE_MS)
        val store = object : PageServer.TokenStore {
            override fun all() = prefs.getStringSet("tokens", emptySet())!!
            override fun add(token: String) = prefs.edit().putStringSet("tokens", all() + token).apply()
        }
        val s = PageServer(
            store,
            onPin = { runOnUiThread { pinText.text = "연결 번호 $it" } },
            onOpen = { runOnUiThread { open(it) } },
            onLog = { EventLog.read(this) },
            onLogSent = { EventLog.remove(this, it); EventLog.add(this, "여기까지 보냄 · 앱 ${BuildConfig.VERSION_NAME}") },
        )
        s.start()
        server = s
        // 등록 해제가 끝나기 전에 같은 객체를 다시 쓰면 예외가 나므로 매번 새로 만든다.
        val r = Registration()
        registration = r
        nsd.registerService(
            NsdServiceInfo().apply {
                serviceName = "리모웹 (${Build.MODEL})"
                serviceType = PageServer.SERVICE_TYPE
                port = s.port
            },
            NsdManager.PROTOCOL_DNS_SD, r,
        )
    }

    override fun onStop() {
        web.removeCallbacks(sample)
        web.removeCallbacks(askReload)
        web.removeCallbacks(unstickNext)
        unstickNext = null
        web.removeCallbacks(recovery) // 앱을 나간 뒤에 영상이 저절로 뜨지 않게
        registration?.let { runCatching { nsd.unregisterService(it) } }
        server?.stop()
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing) Updater.reset()
        web.removeCallbacks(recovery)
        web.removeCallbacks(allowSleep)
        web.removeCallbacks(unstickNext)
        web.destroy()
        super.onDestroy()
    }

    private inner class Client : WebViewClient() {
        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            address.setText(url)
            going = false
            // 구형 WebView는 문서 시작 스크립트를 지원하지 않는다.
            if (adblock && adblockHandler == null) view.evaluateJavascript(adblockJs, null)
            if (colorHandler == null) view.evaluateJavascript(playingJs, null)
            if (colorHandler == null) view.evaluateJavascript(editJs, null)
            if (colorHandler == null) view.evaluateJavascript(ColorBoost.js(ColorBoost.level(this@BrowserActivity)), null)
            log("페이지 ${EventLog.short(url)} · ${EventLog.ram(this@BrowserActivity)}")
        }

        override fun onPageFinished(view: WebView, url: String) {
            prefs.edit().putString("last", url).apply()
            if (restoreFullscreen) web.postDelayed({ returnToFullscreen(6) }, 2_000)
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            if (request.isForMainFrame) {
                detector.clear()
                runOnUiThread { showPlayButton() }
            }
            if (adblock && AdBlock.blocks(request.url.toString())) {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            if (adblock && request.requestHeaders["Accept"].orEmpty().startsWith("image/") && AdBlock.imageKey(request.url.toString()) in adImages) {
                return WebResourceResponse("image/gif", null, ByteArrayInputStream(AdBlock.PIXEL))
            }
            if (detector.onRequest(request.url.toString(), request.requestHeaders)) {
                log("영상 찾음 ${EventLog.short(request.url.toString())}")
                runOnUiThread { showPlayButton() }
            }
            return null
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            log("HTTP ${response.statusCode} ${EventLog.short(request.url.toString())}")
            // 조각 하나가 깨졌거나 영상 주소의 기한이 끝나면 403이 되풀이된다. 어느 쪽인지는 조금 넘겨 봐야 안다.
            val now = SystemClock.elapsedRealtime()
            if (response.statusCode == 403) {
                if (now - refusedAt > 30_000) {
                    refusedAt = now
                    refused = 0
                }
                refused++
            }
            if (refused >= 3 && fullscreen != null) {
                if (unstickNext == null) {
                    reloadedAt = 0.0
                    unstick(2)
                } else stuckTicks = 2
            }
            // 410은 기한이 끝난 것이라 페이지를 새로 열어야 이어진다.
            if (response.statusCode == 410 && !request.isForMainFrame) renew()
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) =
            log("${error.description} ${EventLog.short(request.url.toString())}")

        // 메모리 부족 등으로 웹 엔진이 죽으면 앱까지 꺼지지 않게 화면을 다시 만든다.
        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            log("웹 엔진 종료 crash=${detail.didCrash()} · ${EventLog.ram(this@BrowserActivity)}")
            // 전체화면이 먼저 풀리고 나서 여기로 올 수도 있다.
            restoreFullscreen = fullscreen != null || SystemClock.elapsedRealtime() - fullscreenEndedAt < 2_000
            recreate()
            return true
        }

        // intent:// 같은 앱 실행 주소는 열지 않는다.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
            request.url.scheme != "http" && request.url.scheme != "https" || adblock && AdBlock.blocks(request.url.toString())
    }

    private inner class Chrome : WebChromeClient() {
        // 플레이어가 페이지를 옮기려다 막히면 이유가 여기로 온다.
        override fun onConsoleMessage(message: ConsoleMessage): Boolean {
            if (going && message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) log("넘기는 중 오류 · ${message.message().take(200)}")
            return false
        }

        override fun onShowCustomView(view: View, callback: CustomViewCallback) {
            fullscreen = view
            fullscreenCallback = callback
            page.addView(view, -1, -1)
            view.setBackgroundColor(0xFF000000.toInt())
            cursor.sleep()
            // 새 영상을 불러오는 중이면 화면이 커지기까지 몇 초 걸린다. 실제로 그려진 뒤에 버튼을 안내한다.
            val now = SystemClock.elapsedRealtime()
            val begin = if (now - fullscreenAskedAt < 15_000) fullscreenAskedAt else now
            showHint("전체화면으로 바꾸는 중…", 15_000)
            awaitFullscreen(view, begin)
            showPlayButton()
        }

        override fun onHideCustomView() {
            log("전체화면 끝")
            fullscreenEndedAt = SystemClock.elapsedRealtime()
            hint.visibility = View.GONE
            fullscreen?.let(page::removeView)
            fullscreen = null
            fullscreenCallback = null
            cursor.wake()
            showPlayButton()
        }
    }

    companion object {
        private const val SAMPLE_MS = 300_000L
        private const val SLEEP_MS = 15 * 60_000L
        private val SKIPS = listOf(3, 6, 10, 15, 20)
        /** 화면을 다시 만들어도 남아 있어야 한다. */
        private var restoreFullscreen = false
        private var renewedAt = -5 * 60_000L
        private const val PAUSE = "document.querySelectorAll('video,audio').forEach(v => v.pause())"
        const val SAMPLE = "https://www.visualon.com/index.php/html5-player-chromecast-demo/"

        fun toUrl(text: String) = when {
            text.startsWith("http://") || text.startsWith("https://") -> text
            ' ' !in text && '.' in text -> "https://$text"
            else -> "https://www.google.com/search?q=" + URLEncoder.encode(text, "UTF-8")
        }
    }
}

/** 누르고 있은 시간만큼 옮길 초. 3초까지는 1초에 1분, 6초까지는 5분, 그 뒤로는 10분씩 간다. */
internal fun holdSeconds(heldMs: Long): Int {
    val s = heldMs / 1000f
    val seconds = minOf(s, 3f) * 60 + (s - 3).coerceIn(0f, 3f) * 300 + maxOf(s - 6, 0f) * 600
    return maxOf(seconds.toInt() / 10 * 10, 10)
}

internal fun clock(seconds: Double): String {
    val t = seconds.toInt()
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}
