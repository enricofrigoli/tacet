package app.tacet.chat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext

/** Light or dark comes from Android, which also knows the user's choice for this app (see `AppParts`). */
@Composable
fun TacetTheme(usesWallpaperColors: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val isDark = isSystemInDarkTheme()
    MaterialExpressiveTheme(
        colorScheme = when {
            usesWallpaperColors && isDark -> dynamicDarkColorScheme(context)
            usesWallpaperColors -> dynamicLightColorScheme(context)
            isDark -> TacetDark
            else -> TacetLight
        },
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}

/**
 * The surfaces of one chat, and of every other page too. A temporary chat has the same hue as a saved one but is
 * darker, in light and in dark mode.
 */
data class ChatColors(
    val background: Color,
    val card: Color,
    val composer: Color,
    val chip: Color,
    /** For program code inside a card. */
    val code: Color,
)

val LocalChatColors = staticCompositionLocalOf<ChatColors> { error("Only inside a chat") }

fun ColorScheme.forChat(isTemporary: Boolean = false): ChatColors {
    val isDark = surface.luminance() < 0.5f
    val background = when {
        isTemporary && isDark -> surfaceContainerLowest
        isTemporary -> lerp(surfaceDim, primary, 0.08f)
        isDark -> lerp(surfaceContainer, surfaceContainerHigh, 0.6f)
        else -> surface
    }
    // In the light, cards are brighter than the background. In the dark, they are lit a little.
    val card = when {
        isDark -> if (isTemporary) surfaceContainer else surfaceContainerHighest
        else -> if (isTemporary) surfaceContainerLow else surfaceContainerLowest
    }
    val composer = when {
        !isDark -> card
        isTemporary -> surfaceContainerHigh
        else -> lerp(surfaceContainerHighest, onSurface, 0.05f)
    }
    return ChatColors(
        background = background,
        card = card,
        composer = composer,
        chip = lerp(composer, onSurface, 0.08f),
        code = if (isDark) surfaceContainerLowest else surfaceContainer,
    )
}
