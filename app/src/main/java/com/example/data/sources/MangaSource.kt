package com.example.data.sources

data class SearchFilters(
    val status: String = "", // "", "ongoing", "completed", "hiatus"
    val language: String = "pt-br",
    val genre: String = "",
    val sortBy: String = "popular", // "popular", "latest", "relevance"
    val catalog: CatalogFilterState = CatalogFilterState()
)

data class SourceManga(
    val sourceId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val subtitle: String = "",
    val isAdult: Boolean = false
) {
    val compositeId: String get() = "$sourceId::$url"
}

data class SourceMangaDetails(
    val sourceId: String,
    val url: String,
    val title: String,
    val coverUrl: String,
    val author: String = "",
    val artist: String = "",
    val description: String = "",
    val status: String = "Desconhecido",
    val genres: List<String> = emptyList(),
    val isAdult: Boolean = false
)

data class SourceChapter(
    val sourceId: String,
    val url: String,
    val title: String,
    val chapterNumber: Float = -1f,
    val scanlator: String = "",
    val language: String = "",
    val uploadedAt: Long = 0L
) {
    val compositeId: String get() = "$sourceId::$url"
}

data class SourcePage(
    val index: Int,
    val imageUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val isLocalFile: Boolean = false,
    /** URLs alternativas (ex.: MangaDex data-saver) tentadas quando [imageUrl] falha. */
    val fallbackImageUrls: List<String> = emptyList()
)

/** A fonte da obra foi removida/descontinuada (ex.: MangaFire); dados locais permanecem intactos. */
class SourceRemovedException(
    val sourceId: String,
    message: String = "A fonte desta obra foi removida ou descontinuada. Você ainda pode ler capítulos baixados, migrar para outra fonte ou excluí-la da biblioteca."
) : java.io.IOException(message)

/**
 * Capítulo que existe somente como link externo (ex.: MangaDex `externalUrl`); não há páginas
 * hospedadas para o leitor.
 */
class ExternalChapterException(
    val externalUrl: String,
    message: String = "Este capítulo está disponível apenas em um site externo. Toque em abrir no navegador para lê-lo."
) : java.io.IOException(message)

data class SourcePageResult(
    val items: List<SourceManga>,
    val hasNextPage: Boolean
)

interface MangaSource {
    val id: String
    val name: String
    val baseUrl: String
    val language: String
    val supportsLatest: Boolean
    val headers: Map<String, String>

    /** Indica se a fonte aplica formato/gênero nativamente em [search] (via [SearchFilters.catalog]). */
    val supportsCatalogFilters: Boolean get() = false

    suspend fun search(
        query: String,
        page: Int = 1,
        filters: SearchFilters = SearchFilters()
    ): SourcePageResult

    suspend fun getPopular(page: Int = 1): SourcePageResult

    suspend fun getLatest(page: Int = 1): SourcePageResult

    suspend fun getMangaDetails(url: String): SourceMangaDetails

    suspend fun getChapters(mangaUrl: String): List<SourceChapter>

    suspend fun getPageUrls(chapterUrl: String): List<SourcePage>
}
