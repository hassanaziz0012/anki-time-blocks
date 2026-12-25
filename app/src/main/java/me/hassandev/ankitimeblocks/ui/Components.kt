package me.hassandev.ankitimeblocks.ui

import android.text.format.DateFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDialog
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Calendar

@Composable
fun SectionTitle(text: String) = Text(
    text,
    Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMediumEmphasized,
    color = MaterialTheme.colorScheme.primary,
)

/** One row of a segmented list. With [checked] it is a switch. */
class RowSpec(
    val title: String,
    val text: String? = null,
    val icon: ImageVector? = null,
    val checked: Boolean? = null,
    val trailing: (@Composable () -> Unit)? = null,
    val below: (@Composable () -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
)

@Composable
fun Rows(rows: List<RowSpec>) = Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
    rows.forEachIndexed { i, row ->
        val shapes = ListItemDefaults.segmentedShapes(i, rows.size)
        val colors = ListItemDefaults.segmentedColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
        val leading: (@Composable () -> Unit)? = row.icon?.let { { Icon(it, null) } }
        val trailing: (@Composable () -> Unit)? = row.checked?.let { { Switch(it, null) } } ?: row.trailing
        val supporting: (@Composable () -> Unit)? = if (row.text == null && row.below == null) null else {
            { Column { row.text?.let { Text(it) }; row.below?.invoke() } }
        }
        if (row.onClick != null) {
            SegmentedListItem(
                onClick = row.onClick, shapes = shapes, colors = colors, leadingContent = leading, trailingContent = trailing, supportingContent = supporting,
                modifier = if (row.checked == null) Modifier else Modifier.semantics { role = Role.Switch; toggleableState = ToggleableState(row.checked) },
            ) { Text(row.title) }
        } else {
            SegmentedListItem(shapes = shapes, colors = colors, leadingContent = leading, trailingContent = trailing, supportingContent = supporting) { Text(row.title) }
        }
    }
}

/** Picks one of a few, as an M3 connected button group. */
@Composable
fun <T> Choice(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onPick: (T) -> Unit) =
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        options.forEachIndexed { i, option ->
            ToggleButton(
                checked = option == selected,
                onCheckedChange = { if (option != selected) onPick(option) },
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                // The default fill is the list row's own colour.
                colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                modifier = Modifier.weight(1f).semantics { role = Role.RadioButton },
            ) { Text(label(option), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }

@Composable
fun Stepper(value: Int, range: IntRange, step: Int, what: String, text: (Int) -> String = { "$it" }, onChange: (Int) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onChange((value - step).coerceIn(range)) }, enabled = value > range.first, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Filled.Remove, "Fewer $what")
        }
        Text(text(value), Modifier.widthIn(min = 56.dp).padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMediumEmphasized, textAlign = TextAlign.Center)
        FilledTonalIconButton(onClick = { onChange((value + step).coerceIn(range)) }, enabled = value < range.last, shapes = IconButtonDefaults.shapes()) {
            Icon(Icons.Filled.Add, "More $what")
        }
    }

/** Minutes since midnight as the phone writes times. */
@Composable
fun timeOfDay(minute: Int): String {
    val time = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, minute / 60 % 24); set(Calendar.MINUTE, minute % 60) }.time
    return DateFormat.getTimeFormat(LocalContext.current).format(time)
}

@Composable
fun TimeDialog(title: String, minute: Int, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val state = rememberTimePickerState(minute / 60 % 24, minute % 60, DateFormat.is24HourFormat(LocalContext.current))
    TimePickerDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, Modifier.padding(bottom = 16.dp), style = MaterialTheme.typography.labelLarge) },
        confirmButton = { TextButton(onClick = { onPick(state.hour * 60 + state.minute); onDismiss() }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) { TimePicker(state) }
}
