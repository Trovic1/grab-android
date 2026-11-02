package com.trovic.grab

import com.trovic.grab.LinkFilter.Verdict.MEDIA
import com.trovic.grab.LinkFilter.Verdict.NOT_MEDIA
import com.trovic.grab.LinkFilter.Verdict.UNKNOWN
import org.junit.Assert.assertEquals
import org.junit.Test

class LinkFilterTest {
    private fun check(expected: LinkFilter.Verdict, vararg urls: String) =
        urls.forEach { assertEquals(it, expected, LinkFilter.quick(it)) }

    @Test fun videoAndAudioPostsAreMedia() = check(
        MEDIA,
        "https://x.com/vwxyz_4/status/2115203529795326309?s=46",
        "https://twitter.com/i/status/1849000000000000000",
        "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        "https://m.youtube.com/watch?feature=share&v=dQw4w9WgXcQ",
        "https://youtu.be/dQw4w9WgXcQ?si=abc",
        "https://youtube.com/shorts/abcDEF12345",
        "https://music.youtube.com/watch?v=abc123def45",
        "https://www.tiktok.com/@chef.ade/video/7312345678901234567",
        "https://vm.tiktok.com/ZMabc123/",
        "https://www.instagram.com/reel/C9xQ2pLk/",
        "https://www.instagram.com/p/C9xQ2pLk/?img_index=1",
        "https://www.facebook.com/reel/1234567890",
        "https://fb.watch/abc123/",
        "https://pin.it/3kd82Ls",
        "https://www.pinterest.co.uk/pin/123456789/",
        "https://www.reddit.com/r/videos/comments/abc123/funny_cat/",
        "https://www.threads.net/@zuck/post/C9xyz",
        "https://vimeo.com/123456789",
        "https://soundcloud.com/artist/track-name",
        "https://example.com/files/clip.mp4",
        "https://cdn.example.org/song.MP3?token=1",
    )

    @Test fun pagesThatAreNotASinglePostAreSkipped() = check(
        NOT_MEDIA,
        "https://x.com/home",
        "https://x.com/vwxyz_4",
        "https://www.youtube.com/@mkbhd",
        "https://www.youtube.com/results?search_query=afrobeats",
        "https://www.instagram.com/someone/",
        "https://www.tiktok.com/@chef.ade",
        "https://www.facebook.com/groups/12345",
        "https://soundcloud.com/discover",
        "https://www.google.com/search?q=grab",
        "https://wa.me/2348000000000",
        "https://play.google.com/store/apps/details?id=com.whatsapp",
        "mailto:someone@example.com",
        "not a link at all",
    )

    @Test fun unknownSitesNeedANetworkCheck() = check(
        UNKNOWN,
        "https://www.bbc.com/news/articles/c123",
        "https://bit.ly/3abcXYZ",
        "https://some-blog.ng/post/how-to-cook",
    )
}
