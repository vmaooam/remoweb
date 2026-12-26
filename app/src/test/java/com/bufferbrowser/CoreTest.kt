package com.bufferbrowser

import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class CoreTest {
    private val d = MediaDetector()
    private fun see(url: String) = d.onRequest(url, mapOf("Referer" to "https://a.com/", "Accept" to "*/*"))

    @Test fun samplePageFindsManifestNotSegments() {
        val h = "https://d1w9xdakxie2rx.cloudfront.net/html5/dash"
        assertFalse(see("https://www.visualon.com/x.js"))
        assertTrue(see("$h/voweb_dash.mpd"))
        assertFalse(see("$h/segment_1080_init.mp4"))
        assertFalse(see("$h/segment_1080_1.m4s"))
        assertEquals(listOf("$h/voweb_dash.mpd"), d.items().map { it.url })
        assertEquals(mapOf("Referer" to "https://a.com/"), d.items()[0].headers)
    }

    @Test fun hlsKeepsMasterOnly() {
        assertTrue(see("https://c.com/v/master.m3u8?t=1"))
        assertFalse(see("https://c.com/v/1080/index.m3u8"))
        assertTrue(see("https://c.com/other/master.m3u8"))
        assertEquals(2, d.items().size)
    }

    @Test fun plainMp4WithQuery() {
        assertTrue(see("https://c.com/movie.MP4?sig=a%2Fb|c"))
        assertFalse(see("file:///sdcard/a.mp4"))
        assertFalse(see("blob:https://c.com/1.mp4"))
    }

    @Test fun sameVideoIgnoresToken() {
        assertTrue(MediaDetector.sameVideo("https://a.com/t1/v.m3u8?k=1", "https://b.com/t2/v.m3u8?k=2"))
        assertFalse(MediaDetector.sameVideo("https://a.com/ad.mp4", "https://a.com/movie.mp4"))
    }

    @Test fun logHidesTokens() {
        assertEquals("a.com/…/v.m3u8", EventLog.short("https://a.com/secret/v.m3u8?token=abc"))
    }

    @Test fun adBlock() {
        assertTrue(AdBlock.blocks("https://ad.doubleclick.net/x.js?a=|b"))
        assertTrue(AdBlock.blocks("https://www.coupang.com/ads/1"))
        assertTrue(AdBlock.blocks("https://tracker.bunny-frame.online/api/c?x=1"))
        assertFalse(AdBlock.blocks("https://bunny-frame.online/video"))
        assertFalse(AdBlock.blocks("https://www.coupang.com/vp/1"))
        assertFalse(AdBlock.blocks("https://notcriteo.com/a.js"))
        assertFalse(AdBlock.blocks("https://a.com/banner/movie.m3u8"))
    }

    @Test fun colorMatrix() {
        fun apply(level: Int, r: Float, g: Float, b: Float) = ColorBoost.matrix(level).let { m ->
            (0..2).map { m[it] * r + m[4 + it] * g + m[8 + it] * b + m[12 + it] }
        }
        assertEquals(listOf(0.2f, 0.5f, 0.7f), apply(0, 0.2f, 0.5f, 0.7f))
        // 검정, 회색, 흰색은 그대로다.
        for (v in listOf(0f, 0.5f, 1f)) apply(1, v, v, v).forEach { assertEquals(v, it, 0.001f) }
        val (r, _, b) = apply(2, 0.7f, 0.5f, 0.3f)
        assertTrue(r - b > 0.4f)
    }

    @Test fun adImageKey() {
        assertEquals("https://a.com/b.GIF", AdBlock.imageKey("https://a.com/b.GIF?t=1#x"))
        assertEquals("https://a.com/img?id=1", AdBlock.imageKey("https://a.com/img?id=1"))
        assertEquals("GIF89a", String(AdBlock.PIXEL, 0, 6))
    }

    @Test fun addressBar() {
        assertEquals("https://naver.com", BrowserActivity.toUrl("naver.com"))
        assertEquals("http://a.b/c", BrowserActivity.toUrl("http://a.b/c"))
        assertTrue(BrowserActivity.toUrl("고양이 영상").startsWith("https://www.google.com/search?q="))
        assertEquals("https://a.com/b?c=1", SendActivity.findUrl("제목 https://a.com/b?c=1"))
        assertNull(SendActivity.findUrl("제목"))
    }

    private val saved = HashSet<String>()
    @Volatile private var pin = ""
    private val opened = ArrayList<String>()

    private val sent = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun server() = PageServer(object : PageServer.TokenStore {
        override fun all() = saved
        override fun add(token: String) { saved.add(token) }
    }, { pin = it }, { opened.add(it) }, { "기록\n" }, { sent.add(it) }).apply { start() }

    private fun post(port: Int, path: String, body: String): Pair<Int, String> {
        val c = URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection
        c.doOutput = true
        c.outputStream.use { it.write(body.toByteArray()) }
        return c.responseCode to if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else ""
    }

    @Test fun pairThenOpen() {
        val s = server()
        val url = "https://a.com/p?x=1&y=한글"
        fun form(t: String, u: String = url) = "token=$t&url=" + URLEncoder.encode(u, "UTF-8")
        assertEquals(401, post(s.port, "/open", form("")).first)
        val first = pin
        val (code, token) = post(s.port, "/pair", "pin=$first")
        assertEquals(200, code)
        assertEquals(48, token.length)
        assertNotEquals("연결 번호는 한 번만 쓸 수 있다", 200, post(s.port, "/pair", "pin=$first").first)
        assertEquals(200, post(s.port, "/open", form(token)).first)
        assertEquals(listOf(url), opened)
        assertEquals(400, post(s.port, "/open", form(token, "file:///etc/hosts")).first)
        assertEquals(400, post(s.port, "/open", form(token, "javascript:alert(1)")).first)
        assertEquals(401, post(s.port, "/open", form("wrong")).first)
        assertEquals(200 to "기록\n", post(s.port, "/log", "token=$token"))
        assertEquals(401, post(s.port, "/log", "token=wrong").first)
        Thread.sleep(200)
        assertEquals(listOf("기록\n"), sent) // 연결된 태블릿이 받아 간 것만 지운다.
        s.stop()
    }

    @Test fun locksAfterFiveWrongPins() {
        val s = server()
        repeat(5) { assertEquals(401, post(s.port, "/pair", "pin=x").first) }
        assertEquals(429, post(s.port, "/pair", "pin=$pin").first)
        s.stop()
    }

    @Test fun rejectsWebPages() {
        val s = server()
        java.net.Socket("127.0.0.1", s.port).use {
            it.getOutputStream().write("POST /pair HTTP/1.1\r\nOrigin: https://evil.com\r\nContent-Length: 10\r\n\r\npin=$pin".toByteArray())
            assertTrue(it.getInputStream().bufferedReader().readLine().contains("403"))
        }
        s.stop()
    }

    @Test fun holdSeek() {
        assertEquals(listOf(30, 180, 1080, 3480), listOf(500L, 3000L, 6000L, 10_000L).map(::holdSeconds))
        assertEquals(listOf("0:05", "12:30", "1:02:03"), listOf(5.0, 750.0, 3723.0).map(::clock))
    }
}
