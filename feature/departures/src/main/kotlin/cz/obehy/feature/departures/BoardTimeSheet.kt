package cz.obehy.feature.departures

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import cz.obehy.core.ui.ObehyTheme
import cz.obehy.core.ui.components.ScrollingChipRow
import cz.obehy.core.ui.components.limeFilterChipColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** How many days ahead a board can be started: the timetables at hand reach about that far. */
private const val DAYS_AHEAD = 7

/** When a board starts: a day of the coming week and a time, or now. */
@Composable
internal fun BoardTimeSheet(
    from: Instant?,
    onDone: (Instant?) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val initial = (from ?: Instant.now()).atZone(zone).toLocalDateTime()
    var day by rememberSaveable {
        mutableLongStateOf(
            initial.toLocalDate().toEpochDay().coerceAtLeast(today.toEpochDay()),
        )
    }
    val time = rememberTimePickerState(initial.hour, initial.minute, DateFormat.is24HourFormat(LocalContext.current))
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        // Whole at once: its buttons are at the bottom.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = ObehyTheme.spacing.l).padding(bottom = ObehyTheme.spacing.xl),
            verticalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ScrollingChipRow {
                repeat(DAYS_AHEAD) { ahead ->
                    val date = today.plusDays(ahead.toLong())
                    FilterChip(
                        selected = date.toEpochDay() == day,
                        onClick = { day = date.toEpochDay() },
                        label = { Text(dayLabel(date, today)) },
                        colors = limeFilterChipColors(),
                    )
                }
            }
            // The dial, not the fields: no keyboard comes up over the sheet.
            TimePicker(time)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ObehyTheme.spacing.s)) {
                OutlinedButton(
                    onClick = { onDone(null) },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.departures_board_now)) }
                Button(
                    onClick = {
                        val picked = LocalDateTime.of(LocalDate.ofEpochDay(day), LocalTime.of(time.hour, time.minute))
                        onDone(picked.atZone(zone).toInstant())
                    },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.departures_board_show)) }
            }
        }
    }
}
