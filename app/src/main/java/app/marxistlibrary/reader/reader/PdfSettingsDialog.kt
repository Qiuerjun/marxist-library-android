package app.marxistlibrary.reader.reader

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.marxistlibrary.reader.settings.PdfAnimation
import app.marxistlibrary.reader.settings.PdfReadingMode
import app.marxistlibrary.reader.settings.PdfSettings
import app.marxistlibrary.reader.ui.LibrarySheet
import app.marxistlibrary.reader.ui.LibraryTabs
import app.marxistlibrary.reader.ui.PublicationHeader
import app.marxistlibrary.reader.ui.PublicationSwitch
import app.marxistlibrary.reader.ui.SettingsHeading

@Composable
internal fun PdfSettingsDialog(settings: PdfSettings, onClose: () -> Unit, onSave: (PdfSettings) -> Unit) {
    var mode by rememberSaveable(settings) { mutableStateOf(settings.mode) }
    var animation by rememberSaveable(settings) { mutableStateOf(settings.animation) }
    var edges by rememberSaveable(settings) { mutableStateOf(settings.tapEdges) }
    LibrarySheet(onDismissRequest = onClose, expanded = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 20.dp)) {
            PublicationHeader("PDF 阅读设置", onClose) {
                TextButton(onClick = { onSave(settings.copy(mode = mode, animation = animation, tapEdges = edges)) }) {
                    Text("应用")
                }
            }
            SettingsHeading("页面排列")
            val modes = mapOf(PdfReadingMode.CONTINUOUS to "纵向连续滚动", PdfReadingMode.PAGED to "横向滑动翻页")
            LibraryTabs(modes.values.toList(), modes.getValue(mode)) { label ->
                mode = modes.entries.first { it.value == label }.key
            }
            SettingsHeading("翻页动画")
            val effects = mapOf(PdfAnimation.SLIDE to "滑动", PdfAnimation.FADE to "淡入", PdfAnimation.NONE to "无动画")
            LibraryTabs(effects.values.toList(), effects.getValue(animation)) { label ->
                animation = effects.entries.first { it.value == label }.key
            }
            PublicationSwitch("点按两侧翻页", edges) { edges = it }
            Text("横向模式下，轻点左侧翻到上一页，轻点右侧翻到下一页。", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
