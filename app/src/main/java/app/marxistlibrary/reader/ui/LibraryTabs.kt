package app.marxistlibrary.reader.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
        Column {
            labels.chunked(columns).forEach { row ->
                Row {
                    row.forEach { label ->
                        val active = label == selected
                        val color by animateColorAsState(if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant, tween(150))
                        val bar by animateDpAsState(if (active) 24.dp else 0.dp, tween(150))
                        Column(Modifier.weight(1f).selectable(active, role = Role.Tab) { choose(label) }
                            .heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            Text(label, color = color, style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            Spacer(Modifier.padding(top = 5.dp).width(bar).height(2.dp).background(color))
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
