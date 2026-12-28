package dev.stan.yotsuba.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.CheckableDropdownMenuItem
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One line of a [Menu]. */
sealed interface MenuLine {
    val label: String

    /** Does something. */
    class Act(override val label: String, val enabled: Boolean = true, val onClick: () -> Unit) : MenuLine

    /** Is on or off by itself. */
    class Switch(override val label: String, val on: Boolean, val onChange: (Boolean) -> Unit) : MenuLine

    /** Is one of a few answers, of which one holds. */
    class Pick(override val label: String, val picked: Boolean, val onPick: () -> Unit) : MenuLine
}

/** A menu whose lines sit in rounded blocks: one for each of [groups] that has any. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Menu(open: Boolean, onDismiss: () -> Unit, vararg groups: List<MenuLine>) = DropdownMenuPopup(open, onDismiss) {
    val shown = groups.filter { it.isNotEmpty() }
    // The popup does not scroll by itself, and a phone held sideways is not high.
    // The padding is room for the shadows, which the scrolling cuts off.
    Column(
        Modifier.width(IntrinsicSize.Max).verticalScroll(rememberScrollState()).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(MenuDefaults.GroupSpacing),
    ) {
        shown.forEachIndexed { at, lines ->
            // The default ground is that of a thread's first post, and in pure black there is no shadow to tell them apart.
            DropdownMenuGroup(MenuDefaults.groupShape(at, shown.size), containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
                lines.forEachIndexed { index, line -> Line(line, index, lines.size, onDismiss) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Line(line: MenuLine, index: Int, count: Int, onDismiss: () -> Unit) {
    val shapes = MenuDefaults.itemShape(index, count)
    val text = @Composable { Text(line.label) }
    val check = @Composable { Icon(Icons.Rounded.Check, null) }
    // No ground of its own for a line that is off: it lies on that of the block.
    val colors = MenuDefaults.selectableItemColors(containerColor = Color.Transparent)
    when (line) {
        is MenuLine.Act -> DropdownMenuItem(
            onClick = { onDismiss(); line.onClick() }, text = text, shape = shapes.shape, enabled = line.enabled,
            // Its text starts where that of the lines with a check does.
            contentPadding = PaddingValues(start = 20.dp, end = 12.dp),
        )
        is MenuLine.Switch -> CheckableDropdownMenuItem(
            checked = line.on, onCheckedChange = { onDismiss(); line.onChange(it) }, text = text, shapes = shapes, checkedLeadingIcon = check,
            colors = colors,
        )
        is MenuLine.Pick -> SelectableDropdownMenuItem(
            selected = line.picked, onClick = { onDismiss(); line.onPick() }, text = text, shapes = shapes, selectedLeadingIcon = check,
            colors = colors,
        )
    }
}
