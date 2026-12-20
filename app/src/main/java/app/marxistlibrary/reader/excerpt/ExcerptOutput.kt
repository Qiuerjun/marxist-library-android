package app.marxistlibrary.reader.excerpt

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private fun PrintPages.write(index: Int, out: OutputStream) {
    val image = draw(index, 1080)
    try {
        check(image.compress(Bitmap.CompressFormat.PNG, 100, out)) { "图片写入失败" }
    } finally {
        image.recycle()
    }
}

internal suspend fun PrintPages.output(context: Context, share: Boolean, file: Uri?, progress: (Int) -> Unit): Intent? {
    val resolver = context.contentResolver
    val stamp = System.currentTimeMillis()
    val name = "文库书摘-$stamp"
    require(count <= 60) { "本次共 $count 张，请缩短选文或改用长图，每次最多 60 张" }
    if (file != null) {
        requireNotNull(resolver.openOutputStream(file, "w")).use { output ->
            if (count == 1) write(0, output)
            else ZipOutputStream(output.buffered()).use { zip ->
                repeat(count) {
                    currentCoroutineContext().ensureActive()
                    progress(it + 1)
                    zip.putNextEntry(ZipEntry("$name-${it + 1}.png"))
                    write(it, zip)
                    zip.closeEntry()
                }
            }
        }
        return null
    }
    val paths = arrayListOf<Uri>()
    if (share) {
        val root = File(context.cacheDir, "excerpts")
        root.listFiles()?.filter { it.lastModified() < stamp - 86_400_000 }?.forEach { it.deleteRecursively() }
        val dir = File(root, UUID.randomUUID().toString())
        check(dir.mkdirs()) { "无法准备分享目录" }
        try {
            repeat(count) {
                currentCoroutineContext().ensureActive()
                progress(it + 1)
                val image = File(dir, "$name-${it + 1}.png")
                image.outputStream().buffered().use { stream -> write(it, stream) }
                paths.add(FileProvider.getUriForFile(context, context.packageName + ".files", image))
            }
            return Intent(if (count > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).apply {
                type = "image/png"
                if (count == 1) putExtra(Intent.EXTRA_STREAM, paths.first())
                else putParcelableArrayListExtra(Intent.EXTRA_STREAM, paths)
                clipData = ClipData.newRawUri(name, paths.first()).apply {
                    paths.drop(1).forEach { addItem(ClipData.Item(it)) }
                }
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } catch (failure: Throwable) {
            dir.deleteRecursively()
            throw failure
        }
    }
    check(Build.VERSION.SDK_INT >= 29)
    var finished = false
    try {
        repeat(count) { i ->
            currentCoroutineContext().ensureActive()
            progress(i + 1)
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "$name-${i + 1}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/文库书摘")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = requireNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            paths.add(uri)
            requireNotNull(resolver.openOutputStream(uri)).use { write(i, it) }
        }
        currentCoroutineContext().ensureActive()
        val ready = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        paths.forEach { check(resolver.update(it, ready, null, null) == 1) }
        finished = true
    } finally {
        if (!finished) paths.forEach { runCatching { resolver.delete(it, null, null) } }
    }
    return null
}
