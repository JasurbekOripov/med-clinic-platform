package uz.medclinic.clinic.reports.telegram

import org.springframework.stereotype.Component
import java.text.MessageFormat
import java.util.Properties

/**
 * Bot messages per language. Telegram has no screen of ours to translate codes, so these texts live in resource files
 * (`telegram/<lang>.properties`, UTF-8) — never in code — in the same three languages as the app.
 */
@Component
class BotTexts {
    private val bundles: Map<String, Properties> = LANGUAGES.associateWith { lang ->
        Properties().apply {
            val stream = requireNotNull(BotTexts::class.java.getResourceAsStream("/telegram/$lang.properties")) { "missing telegram/$lang.properties" }
            stream.reader(Charsets.UTF_8).use(::load)
        }
    }

    fun text(language: String, key: String, vararg args: Any): String {
        val pattern = (bundles[language] ?: bundles.getValue(DEFAULT)).getProperty(key) ?: bundles.getValue(DEFAULT).getProperty(key) ?: key
        // MessageFormat treats ' specially; the texts use ʻ/ʼ, so plain apostrophes are only in user data, never in patterns.
        return if (args.isEmpty()) pattern else MessageFormat(pattern).format(args.map { if (it is Number) it.toString() else it }.toTypedArray())
    }

    companion object {
        const val DEFAULT = "uz-Latn"
        val LANGUAGES = listOf("uz-Latn", "uz-Cyrl", "ru")

        fun language(raw: String?): String = raw?.takeIf { it in LANGUAGES } ?: DEFAULT
    }
}
