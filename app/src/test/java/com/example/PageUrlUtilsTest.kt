package com.example

import com.example.data.sources.PageUrlUtils
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PageUrlUtilsTest {

    @Test
    fun `normalize cleans whitespace, resolves protocol-relative and relative URLs without double-encoding`() {
        val base = "https://site.example.org/manga/obra/cap-1/"

        assertEquals(
            "https://cdn.example.org/cap%201/01.jpg",
            PageUrlUtils.normalize("  \n\t //cdn.example.org/cap 1/01.jpg \r\n ", base)
        )
        assertEquals(
            "https://site.example.org/uploads/cap%2001/02.webp",
            PageUrlUtils.normalize("/uploads/cap 01/02.webp", base)
        )
        assertEquals(
            "https://site.example.org/manga/obra/cap-1/pages/03.png",
            PageUrlUtils.normalize("pages/03.png", base)
        )
        assertEquals(
            "https://cdn.example.org/cap%2001/04.jpg",
            PageUrlUtils.normalize("https://cdn.example.org/cap%2001/04.jpg", base)
        )
    }

    @Test
    fun `isPlaceholder rejects common lazy-load placeholders and accepts valid page URLs`() {
        assertTrue(PageUrlUtils.isPlaceholder("data:image/gif;base64,R0lGODlhAQAB"))
        assertTrue(PageUrlUtils.isPlaceholder("https://site.example.org/assets/loading.gif"))
        assertTrue(PageUrlUtils.isPlaceholder("https://site.example.org/img/spinner.svg"))
        assertTrue(PageUrlUtils.isPlaceholder("https://site.example.org/img/blank.png"))
        assertFalse(PageUrlUtils.isPlaceholder("https://cdn.example.org/cap-01/001.webp"))
    }

    @Test
    fun `extractImageUrl skips placeholders and resolves highest srcset candidate`() {
        val base = "https://site.example.org/manga/obra/cap-1/"

        val lazyImg = Jsoup.parse(
            """<img src="data:image/gif;base64,R0lGODlhAQAB" data-src="/img/loading.gif" data-lazy-src="//cdn.example.org/cap 1/01.webp" />"""
        ).selectFirst("img")

        assertEquals(
            "https://cdn.example.org/cap%201/01.webp",
            PageUrlUtils.extractImageUrl(lazyImg, base)
        )

        val srcsetImg = Jsoup.parse(
            """<img srcset="/img/01-320.jpg 320w, /img/01-1280.jpg 1280w" />"""
        ).selectFirst("img")

        assertEquals(
            "https://site.example.org/img/01-1280.jpg",
            PageUrlUtils.extractImageUrl(srcsetImg, base, preferHighestSrcset = true)
        )
    }
}