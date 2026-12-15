package app.marxistlibrary.reader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

@Composable
internal fun NoteDialog(
    title: String, initial: String = "", selection: String = "", dismiss: () -> Unit, save: (String) -> Unit
) {
    var draft by rememberSaveable { mutableStateOf(initial) }
    Dialog(onDismissRequest = dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            // A landscape keyboard can leave less room than a fixed dialog header and footer need.
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (selection.isNotBlank()) {
                    Text(selection.take(160), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                OutlinedTextField(draft, { draft = it.take(10_000) }, Modifier.fillMaxWidth(),
                    label = { Text("笔记") }, minLines = 3, maxLines = 6)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = dismiss) { Text("取消") }
                    TextButton(onClick = { save(draft) }) { Text("保存") }
                }
            }
        }
    }
}
