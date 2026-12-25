package eu.kanade.tachiyomi.extension.en.imagefap

import eu.kanade.tachiyomi.source.model.FilterList
import eu.kanade.tachiyomi.source.model.MangasPage
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.model.SMangaUpdate
import eu.kanade.tachiyomi.source.online.HttpSource
import okhttp3.Request
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URLEncoder

class ImageFap : HttpSource() {

    override val name = "ImageFap"
    override val baseUrl = "https://www.imagefap.com"
    override val lang = "en"
    override val supportsLatest = true

    private fun fetch(url: String, referer: String? = null): Document {
        val request = Request.Builder()
            .url(url)
            .headers(headers)
            .apply {
                if (referer != null) header("Referer", referer)
            }
            .build()

        val html = client.newCall(request).execute().use {
            it.body?.string() ?: ""
        }

        return Jsoup.parse(html, url)
    }

    private fun absoluteUrl(raw: String): String? {
        if (raw.isBlank() || raw.startsWith("data:")) return null

        return when {
            raw.startsWith("http") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "$baseUrl$raw"
            else -> "$baseUrl/$raw"
        }
    }

    private fun imageUrl(element: Element): String? {
        val attributes = listOf(
            "original",
            "data-original",
            "data-src",
            "data-lazy-src",
            "src"
        )

        for (attribute in attributes) {
            val result = absoluteUrl(element.attr(attribute))
            if (result != null) return result
        }

        return null
    }

    private fun galleryId(url: String): String? {
        val match = Regex(
            """(?:/gallery/|/pictures/)(\d+)|[?&]gid=(\d+)"""
        ).find(url) ?: return null

        return match.groupValues[1].ifBlank {
            match.groupValues[2]
        }
    }

    private fun galleryUrl(url: String): String {
        val id = galleryId(url) ?: return url
        return "$baseUrl/gallery/$id"
    }

    private fun parseGalleries(document: Document): List<SManga> {
        return document.select("a[href]")
            .mapNotNull { link ->
                val href = link.absUrl("href")
                    .substringBefore("#")

                val id = galleryId(href) ?: return@mapNotNull null
                val canonicalUrl = "$baseUrl/gallery/$id"

                val img = link.selectFirst("img")

                val cover = img?.let { imageUrl(it) }
                    ?: imageUrl(link)

                val title = link.text().trim()
                    .ifBlank { img?.attr("alt").orEmpty() }
                    .ifBlank { img?.attr("title").orEmpty() }
                    .ifBlank { link.attr("title").trim() }
                    .ifBlank { "Gallery $id" }

                SManga.create().apply {
                    url = canonicalUrl
                    this.title = title
                    thumbnail_url = cover
                }
            }
            .distinctBy { it.url }
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        val document = fetch(
            "$baseUrl/gallery.php?type=0&gen=0&sort=pics&order=1&page=$page"
        )

        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val document = fetch(
            "$baseUrl/gallery.php?type=0&gen=0&sort=date&order=1&page=$page"
        )

        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList
    ): MangasPage {
        val encoded = URLEncoder.encode(query, "UTF-8")

        val document = fetch(
            "$baseUrl/gallery.php?search=$encoded&type=0&page=$page"
        )

        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean
    ): SMangaUpdate {
        val document = if (fetchDetails || fetchChapters) {
            fetch(manga.url)
        } else {
            null
        }

        val updated = if (fetchDetails && document != null) {
            manga.copyDetails(document)
        } else {
            manga
        }

        val updatedChapters = if (fetchChapters) {
            listOf(
                SChapter.create().apply {
                    name = "Gallery images"
                    url = manga.url
                    chapter_number = 1f
                }
            )
        } else {
            chapters
        }

        return SMangaUpdate(updated, updatedChapters)
    }

    private fun SManga.copyDetails(document: Document): SManga {
        title = document.selectFirst("h1")
            ?.text()
            ?.trim()
            ?.takeIf { it.isNotBlank() } ?: title

        description = document.selectFirst(
            "#cnt_description, .description, .gallery-description"
        )?.text()?.trim()

        return this
    }

    private fun appendImages(
        document: Document,
        referer: String,
        pages: MutableList<Page>,
        seen: MutableSet<String>
    ) {
        val elements = document.select(
            "a[original], img[original], .thumbs a, .thumbs img"
        )

        for (element in elements) {
            val fullUrl = imageUrl(element)
                ?: element.selectFirst("img")?.let { imageUrl(it) }
                ?: continue

            if (!fullUrl.contains("/images/full/")) continue
            if (!seen.add(fullUrl)) continue

            pages.add(
                Page(
                    pages.size,
                    referer,
                    fullUrl
                )
            )
        }
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val id = galleryId(chapter.url) ?: return emptyList()
        val gallery = fetch("$baseUrl/gallery/$id")

        val onePageUrl =
            "$baseUrl/gallery/$id?gid=$id&view=2"

        val onePage = fetch(onePageUrl, gallery.location())

        val pages = mutableListOf<Page>()
        val seen = mutableSetOf<String>()

        // First try the gallery's One Page image list.
        appendImages(
            onePage,
            onePageUrl,
            pages,
            seen
        )

        // If the One Page list does not expose full images,
        // read the individual photo pages.
        if (pages.isEmpty()) {
            val photoLinks = (
                onePage.select("a[href*=/photo/]")
                    .map { it.absUrl("href") } +
                gallery.select("a[href*=/photo/]")
                    .map { it.absUrl("href") }
            ).distinct()

            for (photoUrl in photoLinks) {
                val photo = fetch(photoUrl, onePageUrl)

                appendImages(
                    photo,
                    photoUrl,
                    pages,
                    seen
                )

                // ImageFap loads additional images in blocks of 24.
                var lastImageId = photo.select(
                    ".thumbs a[imageid], a[imageid]"
                ).lastOrNull()?.attr("imageid").orEmpty()

                var offset = 24
                var attempts = 0

                while (
                    lastImageId.isNotBlank() &&
                    attempts < 100
                ) {
                    val partialUrl =
                        "$baseUrl/photo/$lastImageId/" +
                        "?gid=$id&idx=$offset&partial=true"

                    val partial = fetch(partialUrl, photoUrl)
                    val previousCount = pages.size

                    appendImages(
                        partial,
                        partialUrl,
                        pages,
                        seen
                    )

                    val nextImageId = partial.select(
                        ".thumbs a[imageid], a[imageid]"
                    ).lastOrNull()?.attr("imageid").orEmpty()

                    if (
                        pages.size == previousCount ||
                        nextImageId.isBlank() ||
                        nextImageId == lastImageId
                    ) {
                        break
                    }

                    lastImageId = nextImageId
                    offset += 24
                    attempts++
                }
            }
        }

        return pages
    }
}
