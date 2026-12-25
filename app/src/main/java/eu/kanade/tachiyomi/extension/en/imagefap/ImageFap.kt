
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
import java.net.URLEncoder

class ImageFap : HttpSource() {

    override val name = "ImageFap"
    override val baseUrl = "https://www.imagefap.com"
    override val lang = "en"
    override val supportsLatest = true

    private fun request(url: String): Request =
        Request.Builder()
            .url(url)
            .headers(headers)
            .build()

    private fun fetch(url: String): Document {
        val response = client.newCall(request(url)).execute()
        val html = response.use {
            it.body?.string() ?: ""
        }
        return Jsoup.parse(html, baseUrl)
    }

    private fun parseGalleries(document: Document): List<SManga> {
    return document.select("a[href]")
        .mapNotNull { element ->
            val href = element.absUrl("href").substringBefore("#")
            val path = href.substringBefore("?").lowercase()

            val isGallery = path.contains("/gallery/") ||
                path.contains("/pictures/") ||
                (path.endsWith("/gallery.php") &&
                    Regex("[?&]gid=\\d+").containsMatchIn(href))

            if (href.isBlank() || !isGallery) return@mapNotNull null

            val image = element.selectFirst("img")
            val title = element.text().trim()
                .ifBlank { image?.attr("alt")?.trim().orEmpty() }
                .ifBlank { image?.attr("title")?.trim().orEmpty() }

            if (title.isBlank()) return@mapNotNull null

            SManga.create().apply {
                url = href
                this.title = title
                thumbnail_url = image?.absUrl("src")
            }
        }
        .distinctBy { it.url }
    }

    override suspend fun getPopularManga(page: Int): MangasPage {
        val document = fetch("$baseUrl/gallery.php?type=0&gen=0&sort=pics&order=1&filter_size=&filter_date=&page=$page")
        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getLatestUpdates(page: Int): MangasPage {
        val document = fetch("$baseUrl/gallery.php?type=0&gen=0&sort=date&order=1&filter_size=&filter_date=&page=$page")
        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getSearchManga(
        page: Int,
        query: String,
        filters: FilterList
    ): MangasPage {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val document = fetch("$baseUrl/gallery.php?search=$encoded&type=0&page=$page")
        val mangas = parseGalleries(document)
        return MangasPage(mangas, mangas.isNotEmpty())
    }

    override suspend fun getMangaUpdate(
        manga: SManga,
        chapters: List<SChapter>,
        fetchDetails: Boolean,
        fetchChapters: Boolean
    ): SMangaUpdate {
        val updated = if (fetchDetails) {
            val document = fetch(manga.url)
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
        title = document.selectFirst("h1")?.text()?.trim()
            ?.takeIf { it.isNotBlank() } ?: title
        description = document.selectFirst(
            ".description, .gallery-description"
        )?.text()
        return this
    }

    override suspend fun getPageList(chapter: SChapter): List<Page> {
        val document = fetch(chapter.url)

        return document.select("img[src]")
            .mapIndexedNotNull { index, image ->
                val imageUrl = image.absUrl("src")
                if (
                    imageUrl.isBlank() ||
                    imageUrl.contains("logo", ignoreCase = true)
                ) {
                    null
                } else {
                    Page(index, imageUrl = imageUrl)
                }
            }
            .distinctBy { it.imageUrl }
    }
}
