package com.trovic.grab

import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * Decides whether a link points at a single video/audio post before Grab downloads it,
 * so random links (articles, profiles, search pages…) are skipped instead of failing.
 *
 * [quick] needs no network: it knows the URL shapes of the big platforms.
 * [probe] is used for unknown sites: it follows redirects and looks at the content type.
 */
object LinkFilter {
    enum class Verdict { MEDIA, NOT_MEDIA, UNKNOWN }

    private val MEDIA_EXT = setOf(
        "mp4", "m4v", "mov", "webm", "mkv", "3gp", "m3u8",
        "mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac",
    )

    // Sites that never host a single video/audio post at the link itself.
    private val NEVER_MEDIA = listOf(
        "google.com", "goo.gl", "wa.me", "whatsapp.com", "t.me", "telegram.me", "play.google.com",
        "apps.apple.com", "github.com", "wikipedia.org", "amazon.com", "jumia.com.ng", "chatgpt.com", "claude.ai",
    )

    fun quick(url: String): Verdict {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return Verdict.NOT_MEDIA
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return Verdict.NOT_MEDIA
        val host = (uri.host ?: return Verdict.NOT_MEDIA).lowercase()
            .removePrefix("www.").removePrefix("m.").removePrefix("mobile.")
        val path = (uri.rawPath ?: "").lowercase().trimEnd('/')
        val query = uri.rawQuery.orEmpty()

        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        if (ext in MEDIA_EXT) return Verdict.MEDIA

        fun on(vararg hosts: String) = hosts.any { host == it || host.endsWith(".$it") }
        fun p(re: String) = Regex(re).containsMatchIn(path)
        fun yes(b: Boolean) = if (b) Verdict.MEDIA else Verdict.NOT_MEDIA
        val hasPath = path.length > 1

        return when {
            on("youtu.be") -> yes(hasPath)
            on("youtube.com", "youtube-nocookie.com") ->
                yes((path == "/watch" && Regex("(^|&)v=").containsMatchIn(query)) || p("^/(shorts|live|embed|v)/[\\w-]+"))
            host.startsWith("vm.tiktok.") || host.startsWith("vt.tiktok.") -> yes(hasPath)
            on("tiktok.com") -> yes(p("^/@[^/]+/(video|photo)/\\d+") || p("^/t/\\w+") || p("^/v/\\d+"))
            on("instagram.com") -> yes(p("(^|/)(p|reel|reels|tv)/[\\w-]+") || p("^/stories/[^/]+/\\d+") || p("^/share/(p|reel)/\\w+"))
            on("x.com", "twitter.com", "fxtwitter.com", "vxtwitter.com", "fixupx.com") ->
                yes(p("^/[^/]+/status(es)?/\\d+") || p("^/i/status/\\d+"))
            on("fb.watch") -> yes(hasPath)
            on("facebook.com", "fb.com") ->
                yes(p("/(videos|reel|reels)/") || (path == "/watch" && "v=" in query) || p("^/share/(v|r)/") || p("^/watch/\\?") || p("^/reel/\\d+"))
            on("pin.it") -> yes(hasPath)
            Regex("(^|\\.)pinterest\\.[a-z.]+$").containsMatchIn(host) -> yes(p("^/pin/[\\w-]+"))
            on("redd.it") -> yes(hasPath)
            on("reddit.com") -> yes(p("/comments/\\w+") || p("^/r/[^/]+/s/\\w+"))
            on("threads.net", "threads.com") -> yes(p("/post/[\\w-]+"))
            on("snapchat.com") -> yes(p("/spotlight/") || p("^/t/\\w+"))
            on("vimeo.com") -> yes(p("^/(\\d+|video/\\d+|channels/[^/]+/\\d+|groups/[^/]+/videos/\\d+)"))
            on("dai.ly") -> yes(hasPath)
            on("dailymotion.com") -> yes(p("^/video/"))
            on("on.soundcloud.com") -> yes(hasPath)
            on("soundcloud.com") -> {
                val parts = path.split('/').filter { it.isNotEmpty() }
                yes(parts.size == 2 && parts[0] !in setOf("discover", "search", "you", "charts", "upload", "stations") && parts[1] != "sets")
            }
            on("clips.twitch.tv") -> yes(hasPath)
            on("twitch.tv") -> yes(p("^/[^/]+/clip/") || p("^/videos/\\d+"))
            on("linkedin.com") -> yes(p("^/(posts|feed/update)/"))
            on("streamable.com") -> yes(hasPath)
            on("b23.tv") -> yes(hasPath)
            on("bilibili.com") -> yes(p("^/video/"))
            on(*NEVER_MEDIA.toTypedArray()) -> Verdict.NOT_MEDIA
            else -> Verdict.UNKNOWN
        }
    }

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/129.0 Mobile Safari/537.36"

    private fun isMediaType(type: String?): Boolean {
        val t = type.orEmpty().lowercase()
        return t.startsWith("video/") || t.startsWith("audio/") || "mpegurl" in t || "dash+xml" in t
    }

    /** Network check for unknown sites: follows redirects (link shorteners) and reads the content type. */
    fun probe(url: String): Boolean {
        var current = url
        repeat(6) {
            when (quick(current)) {
                Verdict.MEDIA -> return true
                Verdict.NOT_MEDIA -> if (current != url) return false
                Verdict.UNKNOWN -> {}
            }
            val conn = runCatching { URL(current).openConnection() as HttpURLConnection }.getOrNull() ?: return false
            try {
                conn.instanceFollowRedirects = false
                conn.requestMethod = "GET"
                conn.setRequestProperty("Range", "bytes=0-0") // headers only, no big download
                conn.setRequestProperty("User-Agent", UA)
                conn.connectTimeout = 8_000
                conn.readTimeout = 8_000
                val code = conn.responseCode
                if (code in 300..399) {
                    val next = conn.getHeaderField("Location") ?: return false
                    current = URL(URL(current), next).toString()
                    return@repeat
                }
                return code in 200..299 && isMediaType(conn.contentType)
            } catch (e: Exception) {
                return false
            } finally {
                conn.disconnect()
            }
        }
        return false
    }
}
