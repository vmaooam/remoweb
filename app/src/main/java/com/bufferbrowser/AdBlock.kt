package com.bufferbrowser

import java.net.URI

/** 알려진 광고 서버로 가는 요청을 막는다. 화면 안의 팝업과 배너는 assets/adblock.js가 맡는다. */
object AdBlock {
    private val HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "adnxs.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "popads.net", "popcash.net", "propellerads.com", "juicyads.com", "exoclick.com", "exosrv.com",
        "hilltopads.net", "adsterra.com", "mgid.com",
        // 시청자끼리 영상을 주고받게 이어 주는 서버. wss 연결은 assets/adblock.js가 막는다.
        "tracker.bunny-frame.online", "tracker.openwebtorrent.com",
    )

    /** 막은 그림 대신 주는 1x1 투명 GIF. */
    val PIXEL: ByteArray = java.util.Base64.getDecoder().decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")

    /** 광고 그림을 기억할 때 쓰는 이름. 그림 파일이면 주소 뒤에 매번 바뀌는 값은 뺀다. */
    fun imageKey(url: String): String {
        val clean = url.substringBefore('#').substringBefore('?')
        return if (IMAGE.containsMatchIn(clean)) clean else url.substringBefore('#')
    }

    private val IMAGE = Regex("\\.(gif|jpe?g|png|webp|avif|bmp|svg)$", RegexOption.IGNORE_CASE)

    fun blocks(url: String): Boolean {
        val uri = runCatching { URI(url.substringBefore('?').substringBefore('#')) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val path = uri.path.orEmpty()
        if ("/popunder" in path) return true
        if ((host == "coupang.com" || host.endsWith(".coupang.com")) && path.startsWith("/ads")) return true
        // a.b.c → a.b.c, b.c, c 순서로 찾는다.
        return generateSequence(host) { h -> h.substringAfter('.', "").ifEmpty { null } }.any(HOSTS::contains)
    }
}
