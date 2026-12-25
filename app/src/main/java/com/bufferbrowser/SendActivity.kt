package com.bufferbrowser

import android.app.Activity
import android.content.ClipboardManager
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Bundle
import android.text.InputType
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.app.AlertDialog
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** 태블릿 화면. Chrome에서 공유한 페이지를 고른 TV로 보낸다. */
class SendActivity : Activity() {
    private data class Tv(val name: String, val host: String, val port: Int) {
        override fun toString() = "📺  $name"
    }

    private lateinit var address: EditText
    private lateinit var message: TextView
    private var seenClip: String? = null
    private var shared = false
    private lateinit var list: ArrayAdapter<Tv>
    private val prefs by lazy { getSharedPreferences("tablet", MODE_PRIVATE) }
    private val nsd by lazy { getSystemService(NsdManager::class.java) }
    private var discovery: NsdManager.DiscoveryListener? = null
    private val toResolve = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        address = EditText(this).apply {
            hint = "보낼 페이지 주소"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        message = TextView(this).apply { textSize = 16f; setPadding(0, 24, 0, 24) }
        list = ArrayAdapter(this, android.R.layout.simple_list_item_1)
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(address, -1, -2)
            addView(Button(context).apply { text = "붙여넣기"; setOnClickListener { paste() } }, -2, -2)
            addView(message, -1, -2)
            addView(Button(context).apply { text = "TV 로그 가져오기"; setOnClickListener { pickLog() } }, -2, -2)
            addView(ListView(context).apply {
                adapter = list
                setOnItemClickListener { _, _, i, _ -> list.getItem(i)?.let(::send) }
            }, -1, -1)
        })
        readShared(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readShared(intent)
    }

    private fun readShared(intent: Intent) {
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        address.setText(findUrl(text) ?: text)
        shared = true
    }

    private fun copiedUrl(): String? {
        val clip = getSystemService(ClipboardManager::class.java).primaryClip ?: return null
        return if (clip.itemCount == 0) null else findUrl(clip.getItemAt(0).coerceToText(this).toString())
    }

    /** 적혀 있던 주소를 지우고 복사한 링크를 넣는다. */
    private fun paste() {
        val url = copiedUrl()
        if (url == null) message.text = "복사한 링크가 없습니다" else address.setText(url)
    }

    // 클립보드는 화면이 포커스를 얻은 뒤에만 읽을 수 있다. 새로 복사한 링크일 때만 자동으로 넣는다.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) return
        val url = copiedUrl()
        if (url != null && url != seenClip && !shared) address.setText(url)
        seenClip = url
        shared = false
    }

    override fun onStart() {
        super.onStart()
        Updater.check(this)
        list.clear()
        message.text = "TV를 찾는 중… TV에서 앱을 켜 두세요"
        val l = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) = runOnUiThread { toResolve.add(info); resolveNext() }
            override fun onServiceLost(info: NsdServiceInfo) = runOnUiThread {
                (0 until list.count).mapNotNull(list::getItem).filter { it.name == info.serviceName }.forEach(list::remove)
            }
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) = runOnUiThread { message.text = "TV를 찾을 수 없습니다 ($code)" }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
        }
        discovery = l
        nsd.discoverServices(PageServer.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
    }

    override fun onStop() {
        discovery?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        super.onStop()
    }

    // 예전 Android는 한 번에 하나씩만 조회할 수 있다.
    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val info = toResolve.removeFirstOrNull() ?: return
        resolving = true
        nsd.resolveService(info, object : NsdManager.ResolveListener {
            override fun onServiceResolved(r: NsdServiceInfo) = runOnUiThread {
                val host = r.host?.hostAddress
                if (host != null) {
                    (0 until list.count).mapNotNull(list::getItem).filter { it.name == r.serviceName }.forEach(list::remove)
                    list.add(Tv(r.serviceName, if (':' in host) "[$host]" else host, r.port))
                    message.text = "보낼 TV를 고르세요"
                }
                resolving = false
                resolveNext()
            }
            override fun onResolveFailed(i: NsdServiceInfo, code: Int) = runOnUiThread { resolving = false; resolveNext() }
        })
    }

    private fun send(tv: Tv) {
        val url = findUrl(address.text.toString())
        if (url == null) { message.text = "http:// 또는 https:// 로 시작하는 주소를 넣어 주세요"; return }
        val token = prefs.getString(tv.name, null) ?: return askPin(tv)
        message.text = "보내는 중…"
        post(tv, "/open", mapOf("token" to token, "url" to url)) { code, _ ->
            when (code) {
                200 -> message.text = "TV에서 페이지를 열었습니다"
                401 -> askPin(tv)
                else -> message.text = "보내지 못했습니다. 같은 Wi-Fi인지, TV에서 앱이 켜져 있는지 확인하세요"
            }
        }
    }

    private fun pickLog() {
        val tvs = (0 until list.count).mapNotNull(list::getItem)
        when (tvs.size) {
            0 -> message.text = "아직 TV를 찾지 못했습니다. TV에서 앱을 켜 두세요"
            1 -> fetchLog(tvs[0])
            else -> AlertDialog.Builder(this).setItems(tvs.map { it.name }.toTypedArray()) { _, i -> fetchLog(tvs[i]) }.show()
        }
    }

    private fun fetchLog(tv: Tv) {
        val token = prefs.getString(tv.name, null)
        if (token == null) { message.text = "먼저 TV로 페이지를 한 번 보내 연결해 주세요"; return }
        post(tv, "/log", mapOf("token" to token)) { code, body ->
            if (code == 200) {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, body), "TV 로그 보내기"))
            } else message.text = "로그를 가져오지 못했습니다 ($code)"
        }
    }

    private fun askPin(tv: Tv) {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; hint = "6자리 번호" }
        AlertDialog.Builder(this).setTitle("TV의 연결 번호 (안 보이면 커서를 화면 맨 위로)")
            .setView(input)
            .setPositiveButton("연결") { _, _ ->
                post(tv, "/pair", mapOf("pin" to input.text.toString())) { code, body ->
                    when (code) {
                        200 -> { prefs.edit().putString(tv.name, body).apply(); send(tv) }
                        429 -> message.text = "여러 번 틀렸습니다. 30초 뒤 다시 시도하세요"
                        else -> message.text = "번호가 맞지 않습니다"
                    }
                }
            }
            .setNegativeButton("취소", null).show()
    }

    private fun post(tv: Tv, path: String, form: Map<String, String>, done: (Int, String) -> Unit) {
        val body = form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }.toByteArray()
        Thread {
            var code = 0
            var text = ""
            runCatching {
                val c = URL("http://${tv.host}:${tv.port}$path").openConnection() as HttpURLConnection
                c.connectTimeout = 5_000
                c.readTimeout = 5_000
                c.doOutput = true
                c.outputStream.use { it.write(body) }
                code = c.responseCode
                if (code == 200) text = c.inputStream.bufferedReader().readText()
            }
            runOnUiThread { if (!isDestroyed) done(code, text) }
        }.start()
    }

    companion object {
        /** Chrome은 "제목 주소" 형태로 공유하기도 한다. */
        fun findUrl(text: String) = Regex("https?://\\S+").find(text)?.value
    }
}
