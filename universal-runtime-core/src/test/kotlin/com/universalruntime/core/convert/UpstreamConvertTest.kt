package com.universalruntime.core.convert

import com.universalruntime.core.model.ExtensionKind
import com.universalruntime.core.model.PreferenceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpstreamConvertTest {

    @Test
    fun `video source keeps upstream url and headers byte for byte`() {
        val url = "https://cdn.example.com/hls/master.m3u8?token=AbC%2F123&expires=999"
        val payload = listOf(
            mapOf(
                "title" to "1080p",
                "url" to url,
                "quality" to "1080p",
                "headers" to mapOf(
                    "Referer" to "https://site.example/watch/1",
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14)",
                    "Cookie" to "sid=abc; cf_clearance=xyz",
                ),
                "subtitles" to listOf(mapOf("file" to "https://cdn.example.com/sub.vtt", "label" to "en")),
                "resolution" to 1080,
                "isM3u8" to true,
            ),
        )

        val video = UpstreamConvert.videos(payload).single()

        assertEquals(url, video.url)
        assertEquals("1080p", video.quality)
        assertEquals("https://site.example/watch/1", video.headers["Referer"])
        assertEquals("sid=abc; cf_clearance=xyz", video.headers["Cookie"])
        assertTrue(video.isM3u8)
        assertEquals(1, video.subtitles.size)
        assertEquals("https://cdn.example.com/sub.vtt", video.subtitles.single().file)

        val playback = video.toPlaybackRequest()
        assertEquals(url, playback.url)
        assertEquals(video.headers, playback.headers)
        assertTrue(playback.isDirect, "Playback URL must stay a direct origin URL")
    }

    @Test
    fun `cloudstream link headers are read from extraData allHeaders`() {
        val payload = listOf(
            mapOf(
                "url" to "https://stream.example/ep1.mp4",
                "title" to "Stream (720p)",
                "quality" to "720p",
                "extraData" to mapOf(
                    "allHeaders" to mapOf("Origin" to "https://stream.example", "Referer" to "https://stream.example/"),
                ),
                "isM3u8" to false,
                "isDash" to false,
                "type" to 0,
            ),
        )

        val video = UpstreamConvert.videos(payload).single()

        assertEquals("https://stream.example/ep1.mp4", video.url)
        assertEquals("https://stream.example", video.headers["Origin"])
        assertFalse(video.isDash)
    }

    @Test
    fun `missing or unknown quality falls back without touching the url`() {
        val video = UpstreamConvert.videos(listOf(mapOf("url" to "https://x/y.mp4"))).single()
        assertEquals("Default", video.title)
        assertEquals("Default", video.quality)
        assertTrue(video.headers.isEmpty())
    }

    @Test
    fun `paged media reads list and hasNextPage`() {
        val payload = mapOf(
            "list" to listOf(
                mapOf("url" to "/manga/1", "title" to "One", "thumbnail_url" to "https://img/1.jpg", "genre" to listOf("Action")),
                mapOf("url" to "/manga/2", "name" to "Two"),
            ),
            "hasNextPage" to true,
        )

        val page = UpstreamConvert.pagedMedia(payload)

        assertTrue(page.hasNextPage)
        assertEquals(2, page.items.size)
        assertEquals("One", page.items[0].title)
        assertEquals("https://img/1.jpg", page.items[0].cover)
        assertEquals(listOf("Action"), page.items[0].genres)
        assertEquals("Two", page.items[1].title)
    }

    @Test
    fun `media details parse episodes with repeated and absent numbers`() {
        val payload = mapOf(
            "title" to "Show",
            "url" to "/anime/show",
            "cover" to "https://img/cover.jpg",
            "genre" to listOf("Drama", "Fantasy"),
            "episodes" to listOf(
                mapOf("name" to "Episode 1", "url" to "/watch/1", "episode_number" to 1.0f, "season" to 2, "scanlator" to "Subs"),
                mapOf("name" to "Episode 2", "url" to "/watch/2", "episode_number" to -1f),
                mapOf("name" to "Chapter 3", "url" to "/read/3", "episodeNumber" to 3.5),
            ),
        )

        val details = requireNotNull(UpstreamConvert.mediaDetails(payload))

        assertEquals("Show", details.title)
        assertEquals(listOf("Drama", "Fantasy"), details.genres)
        assertEquals(3, details.episodes.size)
        assertEquals(1f, details.episodes[0].number)
        assertEquals(2, details.episodes[0].season)
        assertEquals("Subs", details.episodes[0].scanlator)
        assertNull(details.episodes[1].number, "upstream -1 means unknown")
        assertEquals(3.5f, details.episodes[2].number)

        val upstreamMap = details.episodes[0].toUpstreamEpisodeMap()
        assertEquals("/watch/1", upstreamMap["url"])
        assertEquals(1f, upstreamMap["episode_number"])
    }

    @Test
    fun `empty details payload becomes null instead of a fake object`() {
        assertNull(UpstreamConvert.mediaDetails(emptyMap<String, Any?>()))
        assertNull(UpstreamConvert.mediaDetails(null))
    }

    @Test
    fun `extension kind follows upstream itemType`() {
        val anime = UpstreamConvert.extensionList(
            listOf(
                mapOf(
                    "id" to "123", "name" to "Aniyomi", "itemType" to 1, "lang" to "en",
                    "version" to "14.5", "pkgName" to "eu.kanade.tachiyomi.animeextension.en.example",
                    "supportsLatest" to true,
                ),
            ),
        ).single()
        assertEquals(ExtensionKind.ANIME, anime.kind)
        assertEquals("123", anime.sourceId)
        assertEquals("eu.kanade.tachiyomi.animeextension.en.example", anime.packageName)
        assertTrue(anime.supportsLatest)
        assertFalse(anime.isNsfw)

        val manga = UpstreamConvert.extensionList(listOf(mapOf("id" to "9", "itemType" to 0))).single()
        assertEquals(ExtensionKind.MANGA, manga.kind)
    }

    @Test
    fun `page list keeps per-page headers`() {
        val pages = UpstreamConvert.pages(
            listOf(
                mapOf("url" to "https://cdn/1.jpg", "headers" to mapOf("Referer" to "https://site/")),
                mapOf("url" to "https://cdn/2.jpg"),
            ),
        )
        assertEquals(2, pages.size)
        assertEquals("https://cdn/1.jpg", pages[0].url)
        assertEquals("https://site/", pages[0].headers["Referer"])
        assertEquals(1, pages[1].index)
    }

    @Test
    fun `preferences map types and values`() {
        val prefs = UpstreamConvert.preferences(
            listOf(
                mapOf(
                    "key" to "quality", "title" to "Quality", "type" to "list",
                    "value" to "1080p", "entries" to listOf("720p", "1080p"),
                    "entryValues" to listOf("720", "1080"), "enabled" to true,
                ),
                mapOf("key" to "nsfw", "type" to "switch", "value" to true),
            ),
        )
        assertEquals(PreferenceType.LIST, prefs[0].type)
        assertEquals(setOf("720", "1080"), prefs[0].entryValues.toSet())
        assertEquals(PreferenceType.SWITCH, prefs[1].type)
        assertEquals(true, prefs[1].value)
    }

    @Test
    fun `filters keep their upstream state for round tripping`() {
        val filters = UpstreamConvert.filters(
            listOf(
                mapOf("name" to "Genre", "type" to "Select", "state" to 2, "values" to listOf("A", "B", "C")),
                mapOf("name" to "Sort", "type" to "Sort", "state" to mapOf("index" to 1, "ascending" to true)),
            ),
        )
        assertEquals("Select", filters[0].type)
        assertEquals(2, filters[0].state)
        assertTrue(filters[1].raw!!.containsKey("state"))
    }
}
