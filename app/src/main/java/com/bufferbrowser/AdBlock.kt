package com.bufferbrowser

import java.net.URI

/** 알려진 광고 서버로 가는 요청을 막는다. 화면 안의 팝업과 배너는 assets/adblock.js가 맡는다. */
object AdBlock {
    private val HOSTS = setOf(
        "doubleclick.net", "googlesyndication.com", "googleadservices.com", "adservice.google.com",
        "google-analytics.com", "adnxs.com", "criteo.com", "criteo.net", "taboola.com", "outbrain.com",
        "popads.net", "popcash.net", "propellerads.com", "juicyads.com", "exoclick.com", "exosrv.com",
        "hilltopads.net", "adsterra.com", "mgid.com",
    )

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
