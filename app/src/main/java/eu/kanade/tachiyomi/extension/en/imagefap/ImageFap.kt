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
        val builder = Request.Builder()
            .url(url)
            .headers(headers)

        if (referer != null) {
            builder.header("Referer", referer)
        }

        val html = client.newCall(builder.build()).execute().use {
            it.body?.string() ?: ""
        }

        return Jsoup.parse(html, url)
    }

    private fun getImageUrl(image: Element): String? {
        val raw = listOf(
            image.attr("data-src"),
            image.attr("data-original"),
            image.attr("data-lazy-src"),
            image.attr("src")
        ).firstOrNull {
            it.isNotBlank() && !it.startsWith("data:")
        } ?: return null

        return when {
            raw.startsWith("http") -> raw
            raw.startsWith("//") -> "https:$raw"
            raw.startsWith("/") -> baseUrl + raw
            else -> "$baseUrl/$raw"
        }
    }

    private fun parseGalleries(document: Document): List<SManga> {
        return document.select("a[href]")
            .mapNotNull { element ->
                val href = element.absUrl("href").substringBefore("#")
                val path = href.substringBefore("?").lowercase()

                val isGallery =
                    path.contains("/gallery/") ||
                    path.contains("/pictures/") ||
                    (path.endsWith("/gallery.php") &&
                        Regex("[?&]gid=\\d+").containsMatchIn(href))

                if (href.isBlank() || !isGallery) {
                    return@mapNotNull null
                }

                val image = element.selectFirst("img")
                val title = element.text().trim()
                    .ifBlank { image?.attr("alt").orEmpty() }
                    .ifBlank { image?.attr("title").orEmpty() }
                    .ifBlank { element.attr("title").trim() }

                if (title.isBlank()) return@mapNotNull null

                SManga.create().apply {
                    url = href
                    this.title = title
                    val thumbnail: String? = if (image == null) null else getImageUrl(image)
thumbnail_url = thumbnail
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
            it.text().trim().equals("One Page", ignoreCase = true)
        }?.absUrl("href")

    val galleryPage = if (onePageLink != null) {
        fetch(onePageLink, chapter.url)
    } else {
        gallery
    }

    val photoLinks = galleryPage.select("a[href]")
        .map { it.absUrl("href") }
        .filter { it.contains("/photo/") }
        .distinct()

    val pages = mutableListOf<Page>()
    var imageIndex = 0

    while (imageIndex < photoLinks.size) {
        val photoUrl = photoLinks[imageIndex]
        val photo = fetch(photoUrl, chapter.url)

        val fullImages = photo.select("a[href]")
            .map { it.absUrl("href") }
            .filter {
                it.startsWith("https://cdn.imagefap.com/images/full/")
            }
            .distinct()

        if (fullImages.isEmpty()) break

        for (imageUrl in fullImages) {
            pages.add(Page(pages.size, imageUrl = imageUrl))
        }

        imageIndex += fullImages.size
    }

    return pages
    }
                }
                .firstOrNull {
                    it.startsWith(
                        "https://cdn.imagefap.com/images/full/"
                    )
                }

            if (fullImage != null) {
                pages.add(Page(pages.size, imageUrl = fullImage))
            }
        }

        return pages
    }
}
