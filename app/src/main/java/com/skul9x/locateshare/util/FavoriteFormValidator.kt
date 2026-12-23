package com.skul9x.locateshare.util

/**
 * Outcome produced by [FavoriteFormValidator.validate].
 */
sealed interface FavoriteFormValidationResult {
    data class Valid(
        val name: String,
        val url: String
    ) : FavoriteFormValidationResult

    data class Invalid(
        val nameError: String? = null,
        val urlError: String? = null
    ) : FavoriteFormValidationResult
}

/**
 * Pure-JVM validation and clipboard normalization helper for favorite location forms in
 * `SettingsActivity`, reusing [MapsUrlHelper].
 */
object FavoriteFormValidator {

    const val ERROR_BLANK_NAME = "Vui lòng nhập tên địa điểm"
    const val ERROR_BLANK_URL = MapsUrlHelper.ERROR_BLANK_URL
    const val ERROR_INVALID_URL = MapsUrlHelper.ERROR_INVALID_URL

    /**
     * Validates a favorite's display name and Google Maps URL, trimming surrounding whitespace
     * and normalizing extracted URLs via [MapsUrlHelper.parseAndValidate].
     */
    fun validate(rawName: String?, rawUrl: String?): FavoriteFormValidationResult {
        val trimmedName = rawName?.trim().orEmpty()
        val nameError = if (trimmedName.isEmpty()) ERROR_BLANK_NAME else null

        val urlResult = MapsUrlHelper.parseAndValidate(
            rawInput = rawUrl,
            manualName = trimmedName.ifEmpty { null }
        )

        return when (urlResult) {
            is UrlValidationResult.Invalid -> FavoriteFormValidationResult.Invalid(
                nameError = nameError,
                urlError = urlResult.errorMessage
            )
            is UrlValidationResult.Valid -> {
                if (nameError != null) {
                    FavoriteFormValidationResult.Invalid(
                        nameError = nameError,
                        urlError = null
                    )
                } else {
                    FavoriteFormValidationResult.Valid(
                        name = trimmedName,
                        url = urlResult.url
                    )
                }
            }
        }
    }

    /**
     * Normalizes clipboard contents into a validated URL and suggested favorite name,
     * preserving [existingName] if the user has already typed one.
     */
    fun normalizeClipboardForFavorite(
        rawClipboard: CharSequence?,
        existingName: String? = null
    ): ParsedLocationInput? {
        val parsed = MapsUrlHelper.normalizeClipboardText(rawClipboard) ?: return null
        val suggestedName = if (existingName.isNullOrBlank()) {
            parsed.suggestedName
        } else {
            existingName.trim()
        }
        return ParsedLocationInput(
            url = parsed.url,
            suggestedName = suggestedName
        )
    }
}
