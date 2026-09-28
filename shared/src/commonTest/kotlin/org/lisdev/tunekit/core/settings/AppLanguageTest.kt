package org.lisdev.tunekit.core.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Tests of the [AppLanguage] tag mapping used by the settings store.
 */
class AppLanguageTest {

    /** The system option must be the one stored as "no language at all". */
    @Test
    fun systemOptionHasNoTag() {
        assertNull(AppLanguage.System.tag)
    }

    /** Tags are the persistence contract: they must never be renamed. */
    @Test
    fun languageTagsAreStable() {
        assertEquals("en", AppLanguage.English.tag)
        assertEquals("ru", AppLanguage.Russian.tag)
    }

    /** Every supported tag resolves back to the very language it came from. */
    @Test
    fun supportedTagsRoundTrip() {
        AppLanguage.entries.forEach { language ->
            assertEquals(language, AppLanguage.fromTag(language.tag))
        }
    }

    /** Unknown, empty and missing tags fall back to the system language. */
    @Test
    fun unknownTagFallsBackToSystem() {
        assertEquals(AppLanguage.System, AppLanguage.fromTag("de"))
        assertEquals(AppLanguage.System, AppLanguage.fromTag(""))
        assertEquals(AppLanguage.System, AppLanguage.fromTag(null))
    }
}
