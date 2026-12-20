package app.marxistlibrary.reader.reader

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.marxistlibrary.reader.ui.PublicationHeader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun PdfExcerpt(file: File, number: Int, dismiss: () -> Unit, make: (Bitmap) -> Unit) {
    val context = LocalContext.current.applicationContext
    var error by remember { mutableStateOf(false) }
    val bitmap by produceState<Bitmap?>(null, file, number) {
        val book = IsolatedPdfBook(context)
        try {
            book.open(file)
            value = book.render(number - 1)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { error = true }
        finally { withContext(NonCancellable) { book.close() } }
    }
    var first by remember { mutableStateOf(Offset.Zero) }
    var last by remember { mutableStateOf(Offset(1f, 1f)) }
    val left = minOf(first.x, last.x)
    val top = minOf(first.y, last.y)
    val width = maxOf(first.x, last.x) - left
    val height = maxOf(first.y, last.y) - top
    val color = MaterialTheme.colorScheme.primary
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                PublicationHeader("摘录第 $number 页", dismiss) {
                    TextButton(onClick = { first = Offset.Zero; last = Offset(1f, 1f) }) { Text("整页") }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val image = bitmap
                    if (error) Text("无法读取本页，请返回后重试")
                    else if (image == null) CircularProgressIndicator()
                    else Image(image.asImageBitmap(), "拖动框选 PDF 内容",
                        Modifier.aspectRatio(image.width.toFloat() / image.height)
                            .pointerInput(image) {
                                fun fraction(offset: Offset) = Offset((offset.x / size.width).coerceIn(0f, 1f),
                                    (offset.y / size.height).coerceIn(0f, 1f))
                                detectDragGestures(onDragStart = { first = fraction(it); last = first }) { event, _ ->
                                    event.consume()
                                    last = fraction(event.position)
                                }
                            }.drawWithContent {
                                drawContent()
                                val x = size.width * left
                                val y = size.height * top
                                val w = size.width * width
                                val h = size.height * height
                                val shade = Color.Black.copy(alpha = .48f)
                                drawRect(shade, size = Size(size.width, y))
                                drawRect(shade, Offset(0f, y + h), Size(size.width, size.height - y - h))
                                drawRect(shade, Offset(0f, y), Size(x, h))
                                drawRect(shade, Offset(x + w, y), Size(size.width - x - w, h))
                                drawRect(color, Offset(x, y), Size(w, h), style = Stroke(2.dp.toPx()))
                            })
                }
                Text("拖动框选需要的区域，保留原页图像。", style = MaterialTheme.typography.bodyMedium)
                Button(onClick = {
                    val image = bitmap ?: return@Button
                    val x = (left * image.width).toInt().coerceAtMost(image.width - 1)
                    val y = (top * image.height).toInt().coerceAtMost(image.height - 1)
                    make(Bitmap.createBitmap(image, x, y, (width * image.width).roundToInt().coerceIn(1, image.width - x),
                        (height * image.height).roundToInt().coerceIn(1, image.height - y)))
                }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    enabled = bitmap != null && width >= .025f && height >= .025f) { Text("制作书摘") }
            }
        }
    }
}
