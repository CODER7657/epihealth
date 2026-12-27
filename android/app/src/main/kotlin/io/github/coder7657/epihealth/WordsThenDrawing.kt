package io.github.coder7657.epihealth

import androidx.compose.runtime.Composable
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val SMALLEST_DRAWING = 190.dp

/**
 * The words and the buttons take the room they need, and the drawing gets the rest of the [height]. When too little is
 * left for it, it goes below the buttons, so that nobody has to scroll for the words.
 */
@Composable
fun WordsThenDrawing(
    height: Dp,
    drawing: @Composable () -> Unit,
    words: @Composable () -> Unit,
    buttons: @Composable () -> Unit,
) = Layout(listOf(drawing, words, buttons)) { (drawing, words, buttons), constraints ->
    val natural = Constraints(maxWidth = constraints.maxWidth)
    val above = words.map { it.measure(natural) }
    val below = buttons.map { it.measure(natural) }
    val top = above.sumOf { it.height }
    val bottom = below.sumOf { it.height }
    val rest = height.roundToPx() - top - bottom
    val hasRoom = rest >= SMALLEST_DRAWING.roundToPx()
    val size = Constraints.fixed(constraints.maxWidth, if (hasRoom) rest else SMALLEST_DRAWING.roundToPx())
    val middle = drawing.map { it.measure(size) }
    val all = top + bottom + middle.sumOf { it.height }
    layout(constraints.maxWidth, maxOf(all, height.roundToPx())) {
        // First, so that the shadow under the ring lies behind the buttons.
        middle.forEach { it.place(0, if (hasRoom) top else top + bottom) }
        above.forEach { it.place(0, 0) }
        below.forEach { it.place(0, if (hasRoom) top + size.maxHeight else top) }
    }
}
