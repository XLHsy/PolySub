package icu.nullptr.polyglot.captions

import icu.nullptr.polyglot.util.logD
import icu.nullptr.polyglot.util.logI
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.util.Locale

object CaptionLanguageState {
    data class TrackUpdate(
        val languageChanged: Boolean,
        val trackChanged: Boolean,
    )

    private const val TAG = "CaptionLanguageState"
    private const val AUTO_LANGUAGE = "auto"
    private const val DISABLE_CAPTIONS_OPTION = "DISABLE_CAPTIONS_OPTION"
    private const val AUTO_TRANSLATE_CAPTIONS_OPTION = "AUTO_TRANSLATE_CAPTIONS_OPTION"

    private val languagePattern = Regex("^[A-Za-z]{2,3}([_-][A-Za-z0-9]{2,8}){0,3}$")
    private val validIsoLanguages: Set<String> = Locale.getISOLanguages().toHashSet().apply {
        add("fil")
        add("yue")
        add("cmn")
    }

    @Volatile
    private var sourceLanguage = AUTO_LANGUAGE

    @Volatile
    private var lastTrackSignature = ""

    fun currentSourceLanguage(): String =
        sourceLanguage.ifBlank { AUTO_LANGUAGE }

    fun observeCaptionTrack(track: Any?, source: String): TrackUpdate {
        val info = CaptionTrackInfo.from(track) ?: return TrackUpdate(false, false)
        if (info.isPseudoOption) return TrackUpdate(false, false)

        val prevSig = lastTrackSignature
        val trackChanged = info.signature.isNotBlank() && info.signature != prevSig
        if (info.signature.isNotBlank()) {
            lastTrackSignature = info.signature
        }

        val language = info.languageCode ?: return TrackUpdate(false, trackChanged)
        val previousLang = sourceLanguage
        val langChanged = previousLang != language
        if (langChanged) {
            sourceLanguage = language
            logI(TAG, "Detected YouTube caption language: $previousLang -> $language from $source")
        } else if (trackChanged) {
            logD(TAG, "Detected YouTube caption track switch ($language) from $source")
        }
        return TrackUpdate(languageChanged = langChanged, trackChanged = trackChanged)
    }

    private data class CaptionTrackInfo(
        val languageCode: String?,
        val isPseudoOption: Boolean,
        val signature: String,
    ) {
        companion object {
            fun from(track: Any?): CaptionTrackInfo? {
                if (track == null) return null

                val strings = track.instanceStringValues()
                if (strings.isEmpty()) return null

                val isPseudoOption = strings.any {
                    it == DISABLE_CAPTIONS_OPTION || it == AUTO_TRANSLATE_CAPTIONS_OPTION
                }
                val vssLanguage = strings.firstNotNullOfOrNull { languageFromVssId(it) }
                val directLanguage = strings.firstNotNullOfOrNull { normalizeLanguageCode(it) }

                return CaptionTrackInfo(
                    // Prefer vssId (".en", "a.en", "t.zh-Hans") because arbitrary 2-3 char metadata
                    // strings inside YouTube's SubtitleTrack can otherwise shadow the real track language.
                    languageCode = vssLanguage ?: directLanguage,
                    isPseudoOption = isPseudoOption,
                    signature = strings.joinToString("|"),
                )
            }
        }
    }

    private fun Any.instanceStringValues(): List<String> {
        val values = ArrayList<String>()
        var clazz: Class<*>? = javaClass
        while (clazz != null) {
            for (field in clazz.declaredFields) {
                if (Modifier.isStatic(field.modifiers) || field.type != String::class.java) {
                    continue
                }
                val value = field.getStringOrNull(this)?.trim()
                if (!value.isNullOrEmpty()) {
                    values += value
                }
            }
            clazz = clazz.superclass
        }
        return values
    }

    private fun Field.getStringOrNull(instance: Any): String? =
        runCatching {
            isAccessible = true
            get(instance) as? String
        }.getOrNull()

    private fun normalizeLanguageCode(value: String): String? {
        val trimmed = value.trim()
        if (trimmed == DISABLE_CAPTIONS_OPTION || trimmed == AUTO_TRANSLATE_CAPTIONS_OPTION) {
            return null
        }
        if (trimmed.length > 24 || !languagePattern.matches(trimmed)) {
            return null
        }

        val parts = trimmed.replace('_', '-')
            .split('-')
            .filter { it.isNotBlank() }
        if (parts.isEmpty()) return null

        val primary = when (parts.first().lowercase(Locale.ROOT)) {
            "iw" -> "he"
            "in" -> "id"
            "jw" -> "jv"
            else -> parts.first().lowercase(Locale.ROOT)
        }
        if (primary == "und" || primary == "asr" || primary !in validIsoLanguages) return null

        if (primary == "zh") {
            return normalizeChinese(parts)
        }

        val normalized = buildList {
            add(primary)
            parts.drop(1).forEach { add(normalizeLanguageSubtag(it)) }
        }
        return normalized.joinToString("-")
    }

    private fun normalizeChinese(parts: List<String>): String {
        val lowered = parts.joinToString("-").lowercase(Locale.ROOT)
        return when {
            lowered.contains("hant") || lowered.endsWith("-tw") ||
                lowered.endsWith("-hk") || lowered.endsWith("-mo") -> "zh-Hant"

            lowered.contains("hans") || lowered.endsWith("-cn") ||
                lowered.endsWith("-sg") -> "zh-Hans"

            else -> "zh"
        }
    }

    private fun normalizeLanguageSubtag(value: String): String =
        when (value.length) {
            2 -> value.uppercase(Locale.ROOT)
            4 -> value.lowercase(Locale.ROOT).replaceFirstChar { it.uppercaseChar() }
            else -> value.lowercase(Locale.ROOT)
        }

    private fun languageFromVssId(value: String): String? {
        val trimmed = value.trim()
        if (trimmed.isEmpty() || trimmed == "-") return null

        val candidate = when {
            trimmed.startsWith("a.") -> trimmed.substringAfter("a.")
            trimmed.startsWith(".") -> trimmed.substringAfter(".")
            trimmed.startsWith("t.") -> trimmed.substringAfterLast(".")
            trimmed.startsWith("t") && "." in trimmed -> trimmed.substringAfterLast(".")
            else -> return null
        }
        return normalizeLanguageCode(candidate)
    }
}
