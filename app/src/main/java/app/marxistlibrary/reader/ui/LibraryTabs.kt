package app.marxistlibrary.reader.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

// Wrap as a group instead of cutting off the last category on narrow phones.
@Composable
internal fun LibraryTabs(labels: List<String>, selected: String, choose: (String) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
        val font = with(LocalDensity.current) { MaterialTheme.typography.labelLarge.fontSize.toDp() }
        val width = maxOf(52.dp, font * labels.maxOf { it.length } + 6.dp)
        val columns = if (width * labels.size <= maxWidth) labels.size else (labels.size + 1) / 2
        val motion = LocalMotion.current
        val position by animateFloatAsState(labels.indexOf(selected).coerceAtLeast(0).toFloat(),
            tween(if (motion.moves && columns == labels.size) motion.duration(210) else 0))
        val primary = MaterialTheme.colorScheme.primary
        Column {
            labels.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth().drawBehind {
                    val baseline = size.height - 2.dp.toPx()
                    if (selected in row) {
                        val index = if (columns == labels.size) position else row.indexOf(selected).toFloat()
                        val x = size.width * (index + .5f) / columns
                        val center = if (layoutDirection == LayoutDirection.Rtl) size.width - x else x
                        val radius = minOf(17.dp.toPx(), size.width / columns * .34f)
                        drawLine(primary, Offset(center - radius, baseline), Offset(center + radius, baseline),
                            3.dp.toPx(), StrokeCap.Round)
                    }
                }) {
                    row.forEach { label ->
                        val active = label == selected
                        val color = if (active) primary else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(Modifier.weight(1f).selectable(active, role = Role.Tab) { choose(label) }
                            .heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text(label, color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            Spacer(Modifier.height(5.dp))
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

// Keep the sliding highlight aligned with the icon even at 200% font size or with three-button navigation.
@Composable
internal fun LibraryNavigation(tabs: List<Pair<String, Glyph>>, selected: Int, choose: (Int) -> Unit) {
    val motion = LocalMotion.current
    val indicator by animateFloatAsState(selected.toFloat(), tween(if (motion.moves) motion.duration(220) else 0))
    val colors = MaterialTheme.colorScheme
    val compact = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() < 480.dp }
    Surface {
        Row(Modifier.fillMaxWidth().navigationBarsPadding().selectableGroup().drawBehind {
            val width = size.width / tabs.size
            val x = width * (indicator + .5f)
            val center = if (layoutDirection == LayoutDirection.Ltr) x else size.width - x
            val half = minOf((if (compact) 68.dp else 34.dp).toPx(), width * .46f)
            val radius = if (compact) size.height / 2 - 5.dp.toPx() else 17.dp.toPx()
            drawRoundRect(colors.primaryContainer, Offset(center - half, 5.dp.toPx()),
                Size(half * 2, radius * 2), CornerRadius(radius))
        }) {
            tabs.forEachIndexed { index, (label, glyph) ->
                val active = selected == index
                val color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
                val item = Modifier.weight(1f).selectable(active, role = Role.Tab) { choose(index) }
                val caption: @Composable () -> Unit = {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = color,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                }
                if (compact) Row(item.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    GlyphIcon(glyph, color = color)
                    caption()
                } else Column(item.padding(top = 5.dp, bottom = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.height(34.dp), contentAlignment = Alignment.Center) { GlyphIcon(glyph, color = color) }
                    Spacer(Modifier.height(2.dp))
                    caption()
                }
            }
        }
    }
}
