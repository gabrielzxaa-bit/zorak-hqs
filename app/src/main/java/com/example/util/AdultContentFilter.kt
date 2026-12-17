package com.example.util

import java.text.Normalizer
import java.util.Locale

/**
 * Centralized classifier for +18 / adult content across all manga sources.
 * Normalizes strings (lowercase + diacritic removal) and flags explicit +18
 * tags/genres/badges/ratings while keeping "suggestive" and "ecchi" outside
 * the strict +18 block.
 */
object AdultContentFilter {

    private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
    private val NON_ALNUM_PLUS_REGEX = Regex("[^a-z0-9+]+")

    private val ADULT_KEYWORDS = setOf(
        "adult",
        "adulto",
        "18+",
        "+18",
        "hentai",
        "smut",
        "erotica",
        "pornographic",
        "pornografico",
        "nsfw",
        "doujinshi",
        "mature"
    )

    private val MANGADEX_ADULT_RATINGS = setOf(
        "erotica",
        "pornographic"
    )

    fun normalize(raw: String): String {
        if (raw.isBlank()) return ""
        val decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
        return DIACRITICS_REGEX.replace(decomposed, "")
            .lowercase(Locale.ROOT)
            .trim()
    }

    fun isAdultKeyword(rawTagOrBadge: String?): Boolean {
        if (rawTagOrBadge.isNullOrBlank()) return false
        val normalized = normalize(rawTagOrBadge)
        if (normalized.isEmpty()) return false
        if (normalized in ADULT_KEYWORDS) return true
        val tokens = NON_ALNUM_PLUS_REGEX.split(normalized).filter { it.isNotBlank() }
        return tokens.any { it in ADULT_KEYWORDS }
    }

    fun isAdultTags(tags: Iterable<String>): Boolean =
        tags.any { isAdultKeyword(it) }

    fun isAdultGenresString(genresCsv: String?): Boolean {
        if (genresCsv.isNullOrBlank()) return false
        return genresCsv.split(",", ";", "|", "/").any { isAdultKeyword(it) }
    }

    fun isMangaDexAdultRating(contentRating: String?): Boolean {
        if (contentRating.isNullOrBlank()) return false
        return normalize(contentRating) in MANGADEX_ADULT_RATINGS
    }

    fun isAdultMetadata(
        tags: Iterable<String> = emptyList(),
        badges: Iterable<String> = emptyList(),
        contentRating: String? = null,
        explicitAdultFlag: Boolean = false
    ): Boolean {
        if (explicitAdultFlag) return true
        if (isMangaDexAdultRating(contentRating)) return true
        if (isAdultKeyword(contentRating)) return true
        if (isAdultTags(tags)) return true
        if (isAdultTags(badges)) return true
        return false
    }
}
