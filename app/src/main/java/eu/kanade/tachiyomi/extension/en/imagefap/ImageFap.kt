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

    private fun imageUrl(element: Element): String? {
        val raw = listOf(
            element.attr("original"),
            element.attr("data-original"),
            element.attr("data-src"),
            element.attr("data-lazy-src"),
            element.attr("src")
        ).firstOrNull {
            it.isNotBlank() && !it.startsWith("data:")
        } ?: return null

        return when {
            raw.startsWith("http") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> "$baseUrl$raw"
            else -> "$baseUrl/$raw"
        }
    }

    private fun parseGalleries(document: Document): List<SManga> {
        return document.select("a[href]")
            .mapNotNull { link ->
                val href = link.absUrl("href").substringBefore("#")
                val path = href.substringBefore("?").lowercase()

                val isGallery =
                    path.contains("/gallery/") ||
                    Regex("[?&]gid=\\d+").containsMatchIn(href)

                if (!isGallery || href.isBlank()) {
                    return@mapNotNull null
                }

                val img = link.selectFirst("img")
                val title = link.text().trim()
                    .ifBlank { img?.attr("alt").orEmpty() }
                    .ifBlank { img?.attr("title").orEmpty() }
                    .ifBlank { link.attr("title").trim() }

                if (title.isBlank()) return@mapNotNull null

                val cover: String? = if (img == null) {
    imageUrl(link)
} else {
    imageUrl(link) ?: imageUrl(img)
                }

                SManga.create().apply {
                    url = href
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
            ?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: title

        description = document.selectFirst(
            "#cnt_description, .description, .gallery-description"
        )?.text()?.trim()

        return this
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val gallery = fetch(chapter.url)

        val onePageLink = gallery.select("a[href]")
            .firstOrNull {
                it.text().contains("One Page", ignoreCase = true)
            }?.absUrl("href")

        val galleryDocument = if (onePageLink != null) {
            fetch(onePageLink, chapter.url)
        } else {
            gallery
        }

        val photoLinks = galleryDocument.select("a[href]")
            .map { it.absUrl("href") }
            .filter { it.contains("/photo/") }
            .distinct()

        val pages = mutableListOf<Page>()

        for (photoUrl in photoLinks) {
            val photo = fetch(photoUrl, galleryDocument.location())

            val imageLinks = photo.select(
                ".thumbs > li > a[original], a[original]"
            )

            for (link in imageLinks) {
                val fullUrl = imageUrl(link) ?: continue

                if (!fullUrl.contains("/images/full/")) continue

                pages.add(
                    Page(
                        pages.size,
                        photoUrl,
                        fullUrl
                    )
                )
            }
        }

        return pages.distinctBy { it.imageUrl }
    }
}
