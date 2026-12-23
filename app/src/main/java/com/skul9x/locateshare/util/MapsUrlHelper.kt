package com.skul9x.locateshare.util

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Normalized location input extracted from shared text or clipboard contents.
 */
data class ParsedLocationInput(
    val url: String,
    val suggestedName: String
)

/**
 * Validation outcome produced by [MapsUrlHelper.parseAndValidate].
 */
sealed interface UrlValidationResult {
    data class Valid(
        val url: String,
        val suggestedName: String
    ) : UrlValidationResult

    data class Invalid(
        val errorMessage: String
    ) : UrlValidationResult
}

/**
 * Pure-JVM URL extraction, validation, and clipboard normalization helper shared across
 * `PhoneActivity` (Phase 04) and `SettingsActivity` (Phase 05).
 */
object MapsUrlHelper {

    private val URL_REGEX = Regex("https?://\\S+", RegexOption.IGNORE_CASE)
    private val TRAILING_PUNCTUATION = charArrayOf('.', ',', ';', '\'', '"', '<', '>', ']')

    const val ERROR_BLANK_URL = "Vui lòng nhập hoặc dán link Google Maps"
    const val ERROR_INVALID_URL = "Link không hợp lệ. Hãy nhập URL bắt đầu bằng http:// hoặc https://"

    /**
     * Extracts and cleans the first valid HTTP/HTTPS URL from arbitrary text (such as an
     * `ACTION_SEND` multi-line share block or clipboard snippet).
     */
    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null

        val match = URL_REGEX.find(rawText) ?: return null
        val cleaned = stripTrailingPunctuation(match.value)
        return if (isValidHttpUrl(cleaned)) cleaned else null
    }

    /**
     * Validates that [url] is a single well-formed `http://` or `https://` URL with a dotted host.
     */
    fun isValidHttpUrl(url: String?): Boolean {
        val candidate = url?.trim() ?: return false
        if (candidate.isEmpty() || candidate.any { it.isWhitespace() }) return false

        val parsed = candidate.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false

        val host = parsed.host
        return host.contains('.') && !host.startsWith('.') && !host.endsWith('.')
    }

    /**
     * Checks whether [url] points to a recognized Google Maps host or short-link domain.
     */
    fun isGoogleMapsUrl(url: String?): Boolean {
        if (!isValidHttpUrl(url)) return false
        val parsed = url!!.trim().toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase()
        val path = parsed.encodedPath.lowercase()

        return when {
            host == "maps.app.goo.gl" -> true
            host == "g.page" -> true
            host.startsWith("maps.google.") -> true
            host == "goo.gl" && path.startsWith("/maps") -> true
            (host == "google.com" || host.startsWith("www.google.") || host.startsWith("google.")) &&
                path.startsWith("/maps") -> true
            else -> false
        }
    }

    /**
     * Parses shared or manually entered text, validates the extracted HTTP/HTTPS URL, and
     * determines the best suggested place name (preferring an explicit [manualName]).
     */
    fun parseAndValidate(
        rawInput: String?,
        manualName: String? = null
    ): UrlValidationResult {
        if (rawInput.isNullOrBlank()) {
            return UrlValidationResult.Invalid(ERROR_BLANK_URL)
        }

        val extractedUrl = extractFirstUrl(rawInput)
            ?: return UrlValidationResult.Invalid(ERROR_INVALID_URL)

        val suggestedName = if (!manualName.isNullOrBlank()) {
            manualName.trim()
        } else {
            LocationParser.parseNameFromSharedText(rawInput, extractedUrl)
                .ifBlank { LocationParser.extractNameFromFullUrl(extractedUrl) }
                .trim()
        }

        return UrlValidationResult.Valid(
            url = extractedUrl,
            suggestedName = suggestedName
        )
    }

    /**
     * Returns true when [url] is a Google Maps short link and no place name has been resolved yet.
     */
    fun needsRedirectResolution(url: String, currentName: String): Boolean {
        if (currentName.isNotBlank()) return false
        return url.contains("maps.app.goo.gl", ignoreCase = true) ||
            url.contains("goo.gl/maps", ignoreCase = true)
    }

    /**
     * Normalizes clipboard text into a validated URL and optional suggested place name,
     * returning `null` if the clipboard does not contain a valid HTTP/HTTPS URL.
     */
    fun normalizeClipboardText(rawClipboard: CharSequence?): ParsedLocationInput? {
        return when (val result = parseAndValidate(rawClipboard?.toString())) {
            is UrlValidationResult.Valid -> ParsedLocationInput(
                url = result.url,
                suggestedName = result.suggestedName
            )
            is UrlValidationResult.Invalid -> null
        }
    }

    private fun stripTrailingPunctuation(rawUrl: String): String {
        var result = rawUrl
        while (result.isNotEmpty()) {
            val last = result.last()
            when {
                last in TRAILING_PUNCTUATION -> {
                    result = result.dropLast(1)
                }
                last == ')' && result.count { it == ')' } > result.count { it == '(' } -> {
                    result = result.dropLast(1)
                }
                else -> break
            }
        }
        return result
    }
}
