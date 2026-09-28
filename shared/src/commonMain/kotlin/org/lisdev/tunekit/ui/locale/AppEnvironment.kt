package org.lisdev.tunekit.ui.locale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidedValue
import androidx.compose.runtime.key

/**
 * Platform hook that applies an application locale and exposes the value it
 * was applied from.
 *
 * The implementation follows the "Manage local resource environment" recipe
 * of the Compose Multiplatform documentation: there is no public API to
 * override the resource environment yet, so the platform applies the locale
 * itself and the composition is restarted through [key] to make every
 * `stringResource` call re-resolve its environment.
 */
expect object LocalAppLocale {

    /**
     * Applies [value] as the process locale and returns the provided value
     * that keeps the platform configuration in sync with it.
     *
     * @param value BCP 47 language tag to apply, `null` to restore the
     * system locale.
     * @return Provided value for the platform locale configuration.
     */
    @Composable
    infix fun provides(value: String?): ProvidedValue<*>
}

/**
 * Applies the application language to the whole subtree and restarts it when
 * the language changes.
 *
 * The restart is the point of the wrapper: resource resolution reads
 * `Locale.current` through a plain getter, so only a fresh composition
 * re-evaluates it and reloads every localized string.
 *
 * @param languageTag BCP 47 tag of the selected language, `null` for the
 * system locale.
 * @param content Application content to localize.
 */
@Composable
fun AppEnvironment(
    languageTag: String?,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalAppLocale provides languageTag) {
        key(languageTag) {
            content()
        }
    }
}
