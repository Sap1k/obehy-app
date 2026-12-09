package cz.obehy.core.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex

/** A row of [AnimatedRows]: what it is ([key]), whether it has to lie over its neighbours ([lifted]), and itself. */
class AnimatedRow(
    val key: String,
    val lifted: () -> Boolean = { false },
    val content: @Composable () -> Unit,
)

private class RowSlot(
    var row: AnimatedRow,
    val shown: MutableTransitionState<Boolean>,
)

/** The rows on screen, with those on their way out still where they were. */
private class RowSlots(
    rows: List<AnimatedRow>,
) {
    var slots = rows.map { RowSlot(it, MutableTransitionState(true)) }
        private set

    fun show(rows: List<AnimatedRow>) {
        val old = slots.filter { it.shown.currentState || it.shown.targetState || !it.shown.isIdle }
        val byKey = old.associateBy { it.row.key }
        val wanted = rows.mapTo(mutableSetOf()) { it.key }
        // Whatever leaves does so after the row it stood after.
        val leaving = mutableMapOf<String?, MutableList<RowSlot>>()
        var after: String? = null
        for (slot in old) {
            if (slot.row.key in wanted) {
                after = slot.row.key
            } else {
                slot.shown.targetState = false
                leaving.getOrPut(after) { mutableListOf() } += slot
            }
        }
        val merged = leaving[null].orEmpty().toMutableList()
        for (row in rows) {
            val slot = byKey[row.key]?.also { it.row = row } ?: RowSlot(row, MutableTransitionState(false))
            slot.shown.targetState = true
            merged += slot
            merged += leaving[row.key].orEmpty()
        }
        slots = merged
    }
}

/**
 * [rows] one under another. A row that comes or goes makes or gives back its room with a spring, so
 * the ones after it glide rather than jump; one that stays (by its key) changes in place.
 */
@Composable
fun AnimatedRows(
    rows: List<AnimatedRow>,
    modifier: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val held = remember { RowSlots(rows) }
    held.show(rows)
    Column(modifier) {
        held.slots.forEach { slot ->
            key(slot.row.key) {
                val row = slot.row
                val lifted by remember(row) { derivedStateOf(row.lifted) }
                AnimatedVisibility(
                    slot.shown,
                    // Cut off only while it moves: what it lifts may reach past it.
                    Modifier
                        .zIndex(if (lifted) 1f else 0f)
                        .then(if (slot.shown.isIdle) Modifier else Modifier.clipToBounds()),
                    enter =
                        expandVertically(motion.defaultSpatialSpec(), clip = false) +
                            fadeIn(motion.defaultEffectsSpec()),
                    exit =
                        shrinkVertically(motion.defaultSpatialSpec(), clip = false) +
                            fadeOut(motion.defaultEffectsSpec()),
                ) {
                    Column { row.content() }
                }
            }
        }
    }
}

/** [content] for a [value], fading over to the next one when that changes, so a change gets noticed. */
@Composable
fun <T> Changing(
    value: T,
    modifier: Modifier = Modifier,
    alignment: Alignment = Alignment.TopStart,
    content: @Composable (T) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    AnimatedContent(
        value,
        modifier,
        transitionSpec = {
            (fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.defaultEffectsSpec())).using(null)
        },
        contentAlignment = alignment,
    ) { content(it) }
}
