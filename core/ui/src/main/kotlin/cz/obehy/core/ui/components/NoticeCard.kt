package cz.obehy.core.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.R

/** "passed", for reading out a row of a timeline that has gone by. */
@Composable
fun passedLabel(): String = stringResource(R.string.passed)

/** How many lines of a notice's title show while it's folded. */
private const val FOLDED_TITLE_LINES = 2

/**
 * Something the rider should know about: a disruption, or a journey that isn't working out. [severe]
 * ones stand out in the error colours. A tap [folds] it down to its title and out again, to the
 * [text], whatever of the title didn't fit, and the button that does something about it ([action]);
 * one that doesn't fold is always out.
 */
@Composable
fun NoticeCard(
    title: String,
    modifier: Modifier = Modifier,
    text: String? = null,
    severe: Boolean = true,
    folds: Boolean = true,
    startsOut: Boolean = false,
    action: String? = null,
    onAction: () -> Unit = {},
) {
    val tone = if (severe) CardTone.Severe else CardTone.Calm
    val motion = MaterialTheme.motionScheme
    var open by rememberSaveable(title) { mutableStateOf(startsOut) }
    var cutShort by remember(title) { mutableStateOf(false) }
    val out = open || !folds
    val tappable = folds && (text != null || action != null || cutShort)
    val chevron by animateFloatAsState(if (out) 180f else 0f, motion.fastSpatialSpec())
    val label = stringResource(if (out) R.string.notice_less else R.string.notice_more)
    ToneCard(tone, modifier, onClick = { open = !open }.takeIf { tappable }, onClickLabel = label) {
        // Icons as tall as a line of the title, all from the top: they stay by its first line as it unfolds.
        Row(
            Modifier.fillMaxWidth().animateContentSize(motion.defaultSpatialSpec()),
            horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.m),
        ) {
            Icon(Icons.Rounded.WarningAmber, contentDescription = null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.xs)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMediumEmphasized,
                    maxLines = if (out) Int.MAX_VALUE else FOLDED_TITLE_LINES,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (it.hasVisualOverflow) cutShort = true },
                )
                if (out) {
                    text?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    action?.let {
                        Button(
                            onClick = onAction,
                            shapes = ButtonDefaults.shapes(),
                            colors =
                                if (severe) {
                                    ButtonDefaults.buttonColors(tone.content, tone.container)
                                } else {
                                    ButtonDefaults.buttonColors()
                                },
                        ) { Text(it) }
                    }
                }
            }
            if (tappable) {
                Icon(Icons.Rounded.ExpandMore, contentDescription = null, modifier = Modifier.rotate(chevron))
            }
        }
    }
}
