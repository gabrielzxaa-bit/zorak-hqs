package com.example.data.sources

/**
 * Formato/tipo da obra, mapeado para o idioma original usado pelo MangaDex (`originalLanguage[]`).
 */
enum class WorkFormat(val label: String, val originalLanguages: List<String>) {
    MANGA("Mangá", listOf("ja")),
    MANHWA("Manhwa", listOf("ko")),
    MANHUA("Manhua", listOf("zh", "zh-hk")),
    COMIC("HQ / Outros", listOf("en", "pt-br", "fr", "es"))
}

/**
 * Categoria/gênero exibido em PT-BR.
 * @property key chave estável usada em [CatalogFilterState.genres].
 * @property mangaDexName nome oficial (inglês) da tag em `GET /manga/tag`, usado para resolver o UUID real.
 * @property fallbackTagId UUID embutido caso a chamada de tags falhe.
 */
data class CatalogGenre(
    val key: String,
    val label: String,
    val mangaDexName: String,
    val fallbackTagId: String
)

object CatalogGenres {
    val all: List<CatalogGenre> = listOf(
        CatalogGenre("action", "Ação", "Action", "391b0423-d847-456f-aff0-8b0cfc03066b"),
        CatalogGenre("adventure", "Aventura", "Adventure", "87cc87cd-a395-47af-b27a-93258283bbc6"),
        CatalogGenre("comedy", "Comédia", "Comedy", "4d32cc48-9f00-4cca-9b5a-a839f0764984"),
        CatalogGenre("drama", "Drama", "Drama", "b9af3a63-f058-46de-a9a0-e0c13906197a"),
        CatalogGenre("fantasy", "Fantasia", "Fantasy", "cdc58593-87dd-415e-bbc0-2ec27bf404cc"),
        CatalogGenre("sci_fi", "Ficção Científica", "Sci-Fi", "256c8bd9-4904-4360-bf4f-508a76d67183"),
        CatalogGenre("romance", "Romance", "Romance", "423e2eae-a7a2-4a8b-ac03-a8351462d71d"),
        CatalogGenre("thriller", "Suspense", "Thriller", "07251805-a27e-4d59-b488-f0bfbec15168"),
        CatalogGenre("horror", "Terror", "Horror", "cdad7e68-1419-41dd-bdce-27753074a640"),
        CatalogGenre("mystery", "Mistério", "Mystery", "ee968100-4191-4968-93d3-f82d72be7e46"),
        CatalogGenre("isekai", "Isekai", "Isekai", "ace04997-f6bd-436e-b261-779182193d3d"),
        CatalogGenre("martial_arts", "Artes Marciais", "Martial Arts", "799c202e-7daa-44eb-9cf7-8a3c0441531e"),
        CatalogGenre("slice_of_life", "Slice of Life", "Slice of Life", "e5301a23-ebd9-49dd-a0cb-2add944c7fe9"),
        CatalogGenre("supernatural", "Sobrenatural", "Supernatural", "eabc5b4c-6aff-42f3-b657-3e90cbd00b41"),
        CatalogGenre("psychological", "Psicológico", "Psychological", "3b60b75c-a2d7-4860-ab56-05f391bb889c"),
        CatalogGenre("sports", "Esportes", "Sports", "69964a64-2f90-4d33-beeb-f3ed2875eb4c"),
        CatalogGenre("historical", "Histórico", "Historical", "33771934-028e-4cb3-8744-691e866a923e"),
        CatalogGenre("mecha", "Mecha", "Mecha", "50880a9d-5440-4732-9afb-8f457127e836"),
        CatalogGenre("school_life", "Escolar", "School Life", "caaa44eb-cd40-4177-b930-79d3ef2afe87")
    )

    private val byKey: Map<String, CatalogGenre> = all.associateBy { it.key }

    fun byKey(key: String): CatalogGenre? = byKey[key]

    fun labelFor(key: String): String = byKey[key]?.label ?: key

    val fallbackTagIds: Map<String, String> = all.associate { it.key to it.fallbackTagId }
}

/**
 * Estado imutável dos filtros da aba Explorar.
 * [status] usa as chaves já existentes: "", "ongoing", "completed", "hiatus".
 */
data class CatalogFilterState(
    val formats: Set<WorkFormat> = emptySet(),
    val genres: Set<String> = emptySet(),
    val status: String = ""
) {
    /** Quantidade de filtros ativos (formatos + gêneros + status). */
    val activeFilterCount: Int
        get() = formats.size + genres.size + if (status.isNotBlank()) 1 else 0

    /** Há filtro de formato/gênero (os que dependem de suporte da fonte). */
    val hasFormatOrGenre: Boolean get() = formats.isNotEmpty() || genres.isNotEmpty()

    val isActive: Boolean get() = activeFilterCount > 0

    fun toggleFormat(format: WorkFormat): CatalogFilterState =
        copy(formats = if (format in formats) formats - format else formats + format)

    fun toggleGenre(key: String): CatalogFilterState =
        copy(genres = if (key in genres) genres - key else genres + key)

    fun clear(): CatalogFilterState = CatalogFilterState()
}

/**
 * Montagem dos parâmetros de query do MangaDex para [CatalogFilterState].
 */
object MangaDexFilterQuery {
    /**
     * Retorna pares (chave, valor) sem URL-encoding, na ordem determinística dos enums/catálogo.
     * @param tagIds mapa chave-do-gênero -> UUID real da tag (com fallback embutido).
     */
    fun params(
        filters: CatalogFilterState,
        tagIds: Map<String, String> = CatalogGenres.fallbackTagIds
    ): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        WorkFormat.entries.filter { it in filters.formats }.forEach { format ->
            format.originalLanguages.forEach { out += "originalLanguage[]" to it }
        }
        val selectedTags = CatalogGenres.all
            .filter { it.key in filters.genres }
            .mapNotNull { genre -> (tagIds[genre.key] ?: genre.fallbackTagId).takeIf { it.isNotBlank() } }
        selectedTags.forEach { out += "includedTags[]" to it }
        if (selectedTags.isNotEmpty()) out += "includedTagsMode" to "AND"
        return out
    }

    fun queryString(
        filters: CatalogFilterState,
        tagIds: Map<String, String> = CatalogGenres.fallbackTagIds
    ): String = params(filters, tagIds).joinToString("") { (k, v) -> "&$k=$v" }

    /** Converte o nome (EN) das tags devolvidas por `/manga/tag` em mapa chave -> UUID. */
    fun mapTagsByName(tagsByEnglishName: Map<String, String>): Map<String, String> {
        val result = CatalogGenres.fallbackTagIds.toMutableMap()
        CatalogGenres.all.forEach { genre ->
            val id = tagsByEnglishName.entries
                .firstOrNull { it.key.equals(genre.mangaDexName, ignoreCase = true) }
                ?.value
            if (!id.isNullOrBlank()) result[genre.key] = id
        }
        return result
    }

    fun offsetForPage(page: Int, pageSize: Int): Int = (page - 1).coerceAtLeast(0) * pageSize
}
