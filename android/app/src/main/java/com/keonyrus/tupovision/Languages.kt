package com.keonyrus.tupovision

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/**
 * Two independent languages: the interface (English or Russian, see res/values*) and the
 * conversation (any language the phone can recognise and speak).
 */
object Languages {
  /** Offered for the conversation. Whether one works depends on the phone's speech services. */
  private val TAGS =
      listOf(
          "ar-EG", "bg-BG", "cs-CZ", "da-DK", "de-DE", "el-GR", "en-GB", "en-US", "es-ES", "es-MX",
          "fi-FI", "fr-FR", "he-IL", "hi-IN", "hu-HU", "id-ID", "it-IT", "ja-JP", "ko-KR", "nb-NO",
          "nl-NL", "pl-PL", "pt-BR", "pt-PT", "ro-RO", "ru-RU", "sk-SK", "sv-SE", "th-TH", "tr-TR",
          "uk-UA", "vi-VN", "zh-CN",
      )

  val options: List<Pair<String, String>> by lazy { TAGS.map { it to name(it) }.sortedBy { it.second } }

  val interfaceOptions = listOf("en" to "English", "ru" to "Русский")

  /** The language's own name for itself. */
  fun name(tag: String): String {
    val locale = Locale.forLanguageTag(tag)
    return locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }
  }

  /** Language of the phone, whatever the interface language of this app is. */
  fun ofPhone(context: Context): String {
    val locales =
        if (Build.VERSION.SDK_INT >= 33) {
          context.getSystemService(LocaleManager::class.java).systemLocales
        } else {
          Resources.getSystem().configuration.locales
        }
    val locale = if (locales.isEmpty) Locale.getDefault() else locales[0]
    // Drop extensions such as the phone's number or calendar format: speech services reject them.
    return Locale(locale.language, locale.country).toLanguageTag()
  }

  /** A string resource in the given language; English when there is no translation. */
  fun string(context: Context, tag: String, id: Int, vararg args: Any): String {
    val config = Configuration(context.resources.configuration)
    config.setLocale(Locale.forLanguageTag(tag))
    return context.createConfigurationContext(config).getString(id, *args)
  }

  /** Android 13+ keeps the language of each app; below that the interface follows the phone. */
  val canPickAppLanguage = Build.VERSION.SDK_INT >= 33

  fun appLanguage(context: Context): String {
    if (Build.VERSION.SDK_INT < 33) return ""
    val locales = context.getSystemService(LocaleManager::class.java).applicationLocales
    return if (locales.isEmpty) "" else locales[0].language
  }

  /** Empty: as on the phone. */
  fun setAppLanguage(context: Context, tag: String) {
    if (Build.VERSION.SDK_INT < 33) return
    context.getSystemService(LocaleManager::class.java).applicationLocales = LocaleList.forLanguageTags(tag)
  }
}
