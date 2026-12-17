package com.captionstudio.core.model

/**
 * Languages that can be used for caption generation.
 *
 * Keeping this as a small, serializable-friendly enum lets feature modules stay
 * independent from the speech engines and their language-pack identifiers.
 */
enum class CaptionLanguage(
    val code: String,
    val displayName: String,
    val nativeName: String,
    val localeTag: String,
) {
    ENGLISH(
        code = "en",
        displayName = "English",
        nativeName = "English",
        localeTag = "en-IN",
    ),
    HINDI(
        code = "hi",
        displayName = "Hindi",
        nativeName = "हिन्दी",
        localeTag = "hi-IN",
    ),
    ;

    companion object {
        fun fromCode(code: String?): CaptionLanguage? =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) }

        /**
         * Picks a sensible default from the device language, falling back to English.
         */
        fun defaultForLocale(languageCode: String?): CaptionLanguage =
            fromCode(languageCode) ?: ENGLISH
    }
}
