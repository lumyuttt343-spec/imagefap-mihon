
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
import java.io.IOException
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

        val html = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("ImageFap HTTP ${response.code}")
            }
            response.body?.string().orEmpty()
        }

        return Jsoup.parse(html, url)
    }

    private fun absoluteUrl(raw: String): String? {
        if (raw.isBlank() || raw.startsWith("data:")) return null

        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "$baseUrl$raw"
            else -> "$baseUrl/$raw"
        }
    }

    private fun imageUrl(element: Element): String? {
        val attributes = listOf(
            "original",
            "data-original",
            "data-f-src",
            "data-src",
            "data-lazy-src",
            "src"
        )

        for (attribute in attributes) {
            val candidate: String? = absoluteUrl(element.attr(attribute))
            if (candidate != null) return candidate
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

    private fun parseGalleries(document: Document): List<SManga> {
        return document.select("a[href]")
            .mapNotNull { link ->
                val href = link.absUrl("href")
                    .substringBefore("#")

                val id = galleryId(href) ?: return@mapNotNull null
                val img = link.selectFirst("img")

                val cover: String? = if (img == null) {
                    imageUrl(link)
                } else {
                    imageUrl(img) ?: imageUrl(link)
                }

                val title = link.text().trim()
                    .ifBlank { img?.attr("alt").orEmpty() }
                    .ifBlank { img?.attr("title").orEmpty() }
                    .ifBlank { link.attr("title").trim() }
                    .ifBlank { "Gallery $id" }

                SManga.create().apply {
                    url = "$baseUrl/gallery/$id"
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
        val document: Document? = if (fetchDetails || fetchChapters) {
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

    private fun photoLinks(document: Document): List<String> {
        return document.select("a[href*=/photo/]")
            .map { it.absUrl("href") }
            .filter { it.startsWith("$baseUrl/photo/") }
            .distinct()
    }

    private fun fullImageUrls(document: Document): List<String> {
        return document.select("#_navi_cavi a[href], a[href]")
            .map { it.attr("href").trim() }
            .filter {
                it.startsWith("https://cdn.imagefap.com/images/full/") ||
                    it.startsWith("http://cdn.imagefap.com/images/full/")
            }
            .distinct()
    }

    private fun appendFullImages(
        document: Document,
        referer: String,
        pages: MutableList<Page>,
        seen: MutableSet<String>
    ): Int {
        val urls = fullImageUrls(document)

        for (url in urls) {
            if (seen.add(url)) {
                pages.add(
                    Page(
                        pages.size,
                        referer,
                        url
                    )
                )
            }
        }

        return urls.size
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val id = galleryId(chapter.url) ?: return emptyList()

        val galleryUrl = "$baseUrl/gallery/$id"
        val gallery = fetch(galleryUrl)

        val onePageUrl = "$galleryUrl?gid=$id&view=2"
        val onePage = fetch(onePageUrl, galleryUrl)

        val pages = mutableListOf<Page>()
        val seen = mutableSetOf<String>()

        // First check whether the One Page view exposes signed image URLs.
        appendFullImages(
            onePage,
            onePageUrl,
            pages,
            seen
        )

        if (pages.isNotEmpty()) return pages

        // Otherwise use the gallery's individual photo pages.
        val photos = photoLinks(onePage)
        if (photos.isEmpty()) return emptyList()

        var imageIndex = 0
        var attempts = 0

        while (imageIndex < photos.size && attempts < 200) {
            val photoUrl = photos[imageIndex]
            val photo = fetch(photoUrl, onePageUrl)

            val navigation = photo.selectFirst("#_navi_cavi")
            val blockIndex = navigation
                ?.attr("data-idx")
                ?.toIntOrNull() ?: imageIndex

            val totalImages = navigation
                ?.attr("data-total")
                ?.toIntOrNull() ?: photos.size

            // Do not use a block that belongs to a different image index.
            if (blockIndex != imageIndex) break

            val count = appendFullImages(
                photo,
                photoUrl,
                pages,
                seen
            )

            if (count == 0) break

            imageIndex += count
            attempts++

            if (imageIndex >= totalImages) break
        }

        return pages
    }
}
