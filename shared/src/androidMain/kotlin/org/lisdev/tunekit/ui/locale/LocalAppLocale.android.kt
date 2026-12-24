package org.lisdev.tunekit.ui.locale

import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidedValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale as JavaLocale

/**
 * Android implementation of [LocalAppLocale].
 *
 * The locale is applied through [JavaLocale.setDefault]: Compose resolves
 * `Locale.current` from `android.os.LocaleList.getDefault()`, which is
 * documented to follow `Locale.setDefault`. The application resources are
 * never mutated, so the system locale keeps being reported correctly while a
 * custom one is active and can be restored for the `null` (system) value.
 */
actual object LocalAppLocale {

    @Composable
    actual infix fun provides(value: String?): ProvidedValue<*> {
        val configuration = LocalConfiguration.current
        val systemLocale = LocalContext.current.resources.configuration.locales[0]
        val locale = value?.let(JavaLocale::forLanguageTag) ?: systemLocale
        JavaLocale.setDefault(locale)
        return LocalConfiguration.provides(
            Configuration(configuration).apply { setLocale(locale) },
        )
    }
}
