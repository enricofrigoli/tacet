package app.tacet.chat.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {

    private val schemes = mapOf("light" to TacetLight, "dark" to TacetDark)

    @Test
    fun `a temporary chat is darker than a saved one, in light and in dark mode`() {
        for ((name, scheme) in schemes) {
            val saved = scheme.forChat(isTemporary = false).background.luminance()
            val temporary = scheme.forChat(isTemporary = true).background.luminance()
            assertTrue("$name: $temporary is not clearly darker than $saved", temporary < saved * 0.8f)
        }
        // Both have a light and a dark version, in the same hue: green and blue are close, and red is the weakest.
        for ((name, scheme) in schemes) {
            val color = scheme.forChat(isTemporary = true).background
            assertTrue("$name: $color is pink", color.red < color.green && color.red < color.blue)
        }
        assertTrue(TacetLight.forChat(isTemporary = true).background.luminance() > 0.5f)
        assertTrue(TacetDark.forChat(isTemporary = true).background.luminance() < 0.05f)
    }

    @Test
    fun `text is readable on every surface of a chat`() {
        for ((name, scheme) in schemes) for (isTemporary in listOf(false, true)) {
            val chat = scheme.forChat(isTemporary)
            val surfaces = with(chat) { listOf(background, card, composer, chip, code) }
            surfaces.forEachIndexed { i, surface ->
                for (text in listOf(scheme.onSurface, scheme.onSurfaceVariant)) {
                    assertReadable("$name, temporary $isTemporary, surface $i", text, surface)
                }
            }
            assertReadable("$name: link in a card", scheme.primary, chat.card)
        }
    }

    @Test
    fun `text is readable on every coloured part`() {
        for ((name, scheme) in schemes) for ((text, surface) in scheme.pairs()) assertReadable(name, text, surface)
    }

    private fun ColorScheme.pairs() = listOf(
        onPrimary to primary,
        onSecondary to secondary,
        onTertiary to tertiary,
        onPrimaryContainer to primaryContainer,
        onSecondaryContainer to secondaryContainer,
        onTertiaryContainer to tertiaryContainer,
        onErrorContainer to errorContainer,
        primary to forChat().background,
    )

    /** 4.5 to 1 is the usual minimum for normal text (WCAG AA). */
    private fun assertReadable(where: String, text: Color, surface: Color) {
        val (light, dark) = listOf(text.luminance(), surface.luminance()).sortedDescending()
        val contrast = (light + 0.05f) / (dark + 0.05f)
        assertTrue("$where: contrast is only $contrast", contrast >= 4.5f)
    }
}
