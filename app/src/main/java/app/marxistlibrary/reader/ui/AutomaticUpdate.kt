package app.marxistlibrary.reader.ui

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.marxistlibrary.reader.LibraryModel
import app.marxistlibrary.reader.settings.ReadingSettings
import app.marxistlibrary.reader.update.AppUpdateStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

internal fun checkDue(last: Long, now: Long): Boolean =
    last <= 0 || last > now || now - last >= 86_400_000L

@Composable
internal fun AutomaticUpdate(model: LibraryModel, preferences: ReadingSettings, notices: SnackbarHostState) {
    val owner = LocalLifecycleOwner.current
    var version by remember { mutableStateOf("") }
    LaunchedEffect(owner, preferences.checkWifi) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(12_000)
            try {
                val settings = model.settings
                if (!checkDue(settings.current().checkedAt, System.currentTimeMillis())) return@repeatOnLifecycle
                model.mirrors.networkIds.first {
                    it != 0L && (!preferences.checkWifi || model.mirrors.isWifi(model.mirrors.activeNetwork()))
                }
                val prefs = settings.current()
                if (!prefs.checkApp || !checkDue(prefs.checkedAt, System.currentTimeMillis())) return@repeatOnLifecycle
                settings.checkedAt(System.currentTimeMillis())
                val available = model.appUpdates.automatic() ?: return@repeatOnLifecycle
                val number = available.version.toString()
                if (number == prefs.ignoredVersion) return@repeatOnLifecycle
                model.exports.state.first { it == null }
                if (notices.showSnackbar("发现新版本 $number", "查看", duration = SnackbarDuration.Long) ==
                    SnackbarResult.ActionPerformed && model.appUpdates.status.value is AppUpdateStatus.Available) {
                    version = number
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // A failed optional check must never interrupt reading. Manual checks report the error.
            }
        }
    }
    if (version.isNotBlank()) {
        AppUpdateDialog(model.appUpdates, { version = "" }, refresh = false, ignore = {
            val ignored = version
            version = ""
            model.action { model.settings.ignoreVersion(ignored) }
        })
    }
}
