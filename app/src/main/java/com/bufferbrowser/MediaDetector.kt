package com.bufferbrowser

import java.net.URI

data class MediaItemInfo(val url: String, val kind: Kind, val headers: Map<String, String>) {
    enum class Kind { HLS, DASH, FILE }
}

/** 페이지가 보내는 요청을 보고 영상 주소를 골라낸다. */
class MediaDetector {
    private val found = LinkedHashMap<String, MediaItemInfo>()

    @Synchronized fun clear() = found.clear()

    /** 새 영상이면 true. */
    @Synchronized fun onRequest(url: String, headers: Map<String, String>): Boolean {
        val path = try { URI(url.substringBefore('?').substringBefore('#')) } catch (e: Exception) { return false }
        if (path.scheme != "http" && path.scheme != "https") return false
        val name = (path.path ?: "").lowercase()
        val kind = when {
            name.endsWith(".m3u8") -> MediaItemInfo.Kind.HLS
            name.endsWith(".mpd") -> MediaItemInfo.Kind.DASH
            FILES.any(name::endsWith) -> MediaItemInfo.Kind.FILE
            else -> return false
        }
        if (url in found) return false
        // 재생목록이 이미 있으면 mp4 요청은 그 영상의 조각이다.
        if (kind == MediaItemInfo.Kind.FILE && found.values.any { it.kind != MediaItemInfo.Kind.FILE }) return false
        // 같은 폴더 아래의 m3u8은 화질별 재생목록이므로 처음 것(전체 목록)만 남긴다.
        if (kind == MediaItemInfo.Kind.HLS && found.values.any {
                it.kind == kind && url.startsWith(it.url.substringBefore('?').substringBeforeLast('/') + "/")
            }) return false
        if (kind != MediaItemInfo.Kind.FILE) found.values.removeAll { it.kind == MediaItemInfo.Kind.FILE }
        val keep = headers.filterKeys { k -> KEEP.any { it.equals(k, true) } }
        found[url] = MediaItemInfo(url, kind, keep)
        return true
    }

    /** 가장 최근에 찾은 것이 앞에 온다. */
    @Synchronized fun items(): List<MediaItemInfo> = found.values.reversed()

    companion object {
        private fun name(url: String) = url.substringBefore('?').substringBefore('#').substringAfterLast('/')

        /** 주소의 토큰만 바뀐 같은 영상인지. */
        fun sameVideo(a: String, b: String) = name(a) == name(b)

        private val FILES = listOf(".mp4", ".m4v", ".webm", ".mkv", ".mov")
        private val KEEP = listOf("Referer", "Origin", "User-Agent")
    }
}
