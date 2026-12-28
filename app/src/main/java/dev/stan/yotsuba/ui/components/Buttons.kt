package dev.stan.yotsuba.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.FilledTonalButton as MaterialTonalButton
import androidx.compose.material3.IconButton as MaterialIconButton

/** The one thing a screen asks for. Its corners tighten under a finger. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Button(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialButton(onClick, ButtonDefaults.shapes(), modifier, enabled, content = content)

/** A [Button] that does not ask for attention. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FilledTonalButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    MaterialTonalButton(onClick, ButtonDefaults.shapes(), modifier, enabled, content = content)

/** An icon to tap. Its ground goes from round to square under a finger. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun IconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) =
    MaterialIconButton(onClick, IconButtonDefaults.shapes(), modifier, enabled, content = content)

/** A button that is on or off. The one that is on changes shape as well as colour. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun Toggle(
    text: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    shapes: ToggleButtonShapes = ToggleButtonDefaults.shapesFor(ButtonDefaults.MinHeight),
) = ToggleButton(on, onChange, modifier, shapes = shapes) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(ButtonDefaults.IconSize))
        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    }
    Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The shapes of button [index] of [count] that stand against each other. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun connectedShapes(index: Int, count: Int): ToggleButtonShapes = when {
    count == 1 -> ToggleButtonDefaults.shapesFor(ButtonDefaults.MinHeight)
    index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
    index == count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
}

/** A few answers side by side, of which one holds. They share the width there is. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> OneOf(options: List<T>, selected: T, label: @Composable (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) = Row(
    modifier.selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
) {
    options.forEachIndexed { index, option ->
        Toggle(
            label(option), option == selected, { onSelect(option) },
            Modifier.weight(1f).semantics { role = Role.RadioButton },
            shapes = connectedShapes(index, options.size),
        )
    }
}
