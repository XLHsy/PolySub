package icu.nullptr.polyglot.settings

import icu.nullptr.polyglot.R
import icu.nullptr.polyglot.core.ConfigManager
import icu.nullptr.polyglot.core.PolyglotRuntime

object SettingsOptions {

    val providers = listOf(
        SettingsOption(ConfigManager.PROVIDER_GOOGLE, "Google Translate"),
        SettingsOption(ConfigManager.PROVIDER_MICROSOFT, "Microsoft Translator"),
        SettingsOption(ConfigManager.PROVIDER_OPENAI, "OpenAI compatible"),
    )

    val targetLanguages = listOf(
        SettingsOption("en", "English"),
        SettingsOption("zh-Hans", "Chinese (Simplified)"),
        SettingsOption("zh-Hant", "Chinese (Traditional)"),
        SettingsOption("ja", "Japanese"),
        SettingsOption("ko", "Korean"),
        SettingsOption("es", "Spanish"),
        SettingsOption("fr", "French"),
        SettingsOption("de", "German"),
        SettingsOption("ru", "Russian"),
    )

    val subtitleMode: List<SettingsOption>
        get() = listOf(
            SettingsOption(ConfigManager.SUBTITLE_ORIGINAL_FIRST, PolyglotRuntime.res.getString(R.string.subtitle_mode_original_first)),
            SettingsOption(ConfigManager.SUBTITLE_TRANSLATION_FIRST, PolyglotRuntime.res.getString(R.string.subtitle_mode_translation_first)),
            SettingsOption(ConfigManager.SUBTITLE_TRANSLATION_ONLY, PolyglotRuntime.res.getString(R.string.subtitle_mode_translation_only)),
        )

    val learningModes: List<SettingsOption>
        get() = listOf(
            SettingsOption(ConfigManager.LEARNING_BILINGUAL_HIGHLIGHT, "双语字幕 + 生词高亮/简注"),
            SettingsOption(ConfigManager.LEARNING_SEMI_IMMERSIVE, "半沉浸提示（隐藏整句译文）"),
            SettingsOption(ConfigManager.LEARNING_MASKED_TRANSLATION, "盲听遮罩（点击字幕显示译文）"),
            SettingsOption(ConfigManager.LEARNING_CLASSIC_TRANSLATE, "传统纯翻译（不标注生词）"),
        )

    fun learningModeLabel(value: String): String =
        learningModes.firstOrNull { it.value == value }?.label ?: value

    fun enabledSummary(enabled: Boolean): String =
        if (enabled) PolyglotRuntime.res.getString(R.string.enabled)
        else PolyglotRuntime.res.getString(R.string.disabled)

    fun providerLabel(value: String): String =
        providers.firstOrNull { it.value == value }?.label ?: value

    fun languageLabel(value: String): String =
        targetLanguages.firstOrNull { it.value == value }?.label ?: value

    fun subtitleModeLabel(value: String): String =
        subtitleMode.firstOrNull { it.value == value }?.label ?: value

    fun textOrNotSet(value: String): String =
        value.ifBlank { PolyglotRuntime.res.getString(R.string.not_set) }

    fun secretSummary(value: String): String =
        if (value.isBlank()) PolyglotRuntime.res.getString(R.string.not_set) else "********"
}

data class SettingsOption(
    val value: String,
    val label: String,
)
