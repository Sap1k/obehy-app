package cz.obehy.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import cz.obehy.core.ui.ObehyTheme

/** How loudly a [ToneCard] speaks. */
enum class CardTone {
    /** The one thing that matters most on the screen. */
    Main,

    /** Worth knowing. */
    Calm,

    /** Something is wrong. */
    Severe,
    ;

    val container: Color
        @Composable
        get() =
            MaterialTheme.colorScheme.run {
                when (this@CardTone) {
                    Main -> primaryContainer
                    Calm -> secondaryContainer
                    Severe -> errorContainer
                }
            }

    val content: Color
        @Composable
        get() =
            MaterialTheme.colorScheme.run {
                when (this@CardTone) {
                    Main -> onPrimaryContainer
                    Calm -> onSecondaryContainer
                    Severe -> onErrorContainer
                }
            }
}

/**
 * A card that tells the rider something, standing out from the page by its [tone],
 * with the app's shape and padding, its parts one under another, a [ToneCardHeader] first. With
 * [onClick] all of it can be tapped, for what [onClickLabel] says.
 */
@Composable
fun ToneCard(
    tone: CardTone,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val tap = if (onClick == null) Modifier else Modifier.clickable(onClickLabel = onClickLabel, onClick = onClick)
    CompositionLocalProvider(LocalContentColor provides tone.content) {
        Column(
            modifier
                .fillMaxWidth()
                .clip(MaterialTheme.shapes.large)
                .background(tone.container)
                .then(tap)
                .padding(horizontal = ObehyTheme.spacing.l, vertical = ObehyTheme.spacing.m),
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs),
            content = content,
        )
    }
}

/** The first line of a [ToneCard]: a sign, then what it's about. Its [content] gives itself the weight. */
@Composable
fun ToneCardHeader(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Starts a part of a [ToneCard] where the words of its header do, past an icon. */
@Composable
fun Modifier.toneCardIndent(): Modifier = padding(start = ObehyTheme.sizes.icon + ObehyTheme.spacing.m)
