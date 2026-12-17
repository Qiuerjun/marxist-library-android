package app.marxistlibrary.reader

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.content.res.Resources
import android.os.Build
import app.marxistlibrary.reader.settings.DisplayMode
import android.view.ViewTreeObserver
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import app.marxistlibrary.reader.ui.LocalBookTransition
import app.marxistlibrary.reader.ui.TAB_POSITION
import app.marxistlibrary.reader.ui.pageTransition
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import app.marxistlibrary.reader.catalog.LibraryDirectory
import app.marxistlibrary.reader.sources.ArchiveRef
import app.marxistlibrary.reader.ui.CatalogScreen
import app.marxistlibrary.reader.ui.DocumentScreen
import app.marxistlibrary.reader.ui.DownloadScreen
import app.marxistlibrary.reader.ui.Glyph
import app.marxistlibrary.reader.ui.LibraryNavigation
import app.marxistlibrary.reader.ui.LibraryTheme
import app.marxistlibrary.reader.ui.LocalAppDark
import app.marxistlibrary.reader.ui.OriginalPageScreen
import app.marxistlibrary.reader.ui.SearchScreen
import app.marxistlibrary.reader.ui.SettingsScreen
import app.marxistlibrary.reader.ui.ShelfScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable

@Serializable private data object CatalogRoute : NavKey
@Serializable private data class SearchRoute(val collection: String = "", val title: String = "") : NavKey
@Serializable private data object ShelfRoute : NavKey
@Serializable private data class SettingsRoute(val page: String = "") : NavKey
@Serializable private data class DownloadRoute(val id: Int) : NavKey
@Serializable private data class OriginalPageRoute(val address: String) : NavKey

@Serializable
data class DocumentRoute(
    val path: String,
    val anchor: String = "",
    val edition: String = path,
    val parent: String = "",
    val title: String = "",
    val quote: String = "",
    val offset: Int = 0,
    val digest: String = "",
    val textOnly: Boolean = false,
    val ancestors: List<String> = emptyList(),
    val sourceOverride: String? = null
) : NavKey {
    val ref get() = ArchiveRef(path, anchor)

    companion object {
        fun from(position: ReadingPosition) = DocumentRoute(position.path, position.anchor, position.edition,
            title = position.title, quote = position.quote, offset = position.offset, digest = position.digest)

        fun from(bookmark: Bookmark) = DocumentRoute(bookmark.path, bookmark.anchor, bookmark.edition,
            title = bookmark.title, quote = bookmark.quote, offset = bookmark.offset, digest = bookmark.digest)
    }
}

class MainActivity : ComponentActivity() {
    private val request = MutableStateFlow<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) request.value = intent
        // Keep the launch window until the saved palette is available. Never block the UI thread on DataStore.
        val root = window.decorView
        var themed = false
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!themed) return false
                root.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        setContent {
            val model = viewModel<LibraryModel>()
            val ready by model.preferencesReady.collectAsStateWithLifecycle()
            if (ready) {
                LibraryRoot(model)
                SideEffect { themed = true }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        request.value = intent
    }

    @Composable
    private fun LibraryRoot(model: LibraryModel) {
        val preferences by model.preferences.collectAsStateWithLifecycle()
        val incoming by request.collectAsStateWithLifecycle()
        val stack = rememberNavBackStack(CatalogRoute)
        val notices = remember { SnackbarHostState() }
        val current = stack.lastOrNull()
        val tabs = listOf(Triple(CatalogRoute, "文库", Glyph.BOOK), Triple(SearchRoute(), "搜索", Glyph.FIND),
            Triple(ShelfRoute, "书架", Glyph.SHELF))
        fun open(key: NavKey) {
            if (stack.lastOrNull() != key) stack.add(key)
        }
        fun back() {
            if (stack.size > 1) stack.removeAt(stack.lastIndex)
        }
        fun replace(key: DocumentRoute) {
            if (stack.lastOrNull() != key) {
                if (stack.lastOrNull() is DocumentRoute && stack.size > 1) back()
                open(key)
            }
        }
        fun openDirectory(key: DocumentRoute) {
            val index = if (key.path == LibraryDirectory.ref.path) 0 else stack.indexOfLast {
                it is DocumentRoute && it.path == key.path && it.anchor.isEmpty() && !it.textOnly
            }
            if (index < 0) open(key)
            else while (stack.lastIndex > index) back()
        }
        LaunchedEffect(model) { model.messages.collect { notices.showSnackbar(it) } }
        LaunchedEffect(incoming) {
            val supplied = incoming ?: return@LaunchedEffect
            val task = supplied.getIntExtra("download_task", 0)
            if (task > 0) open(DownloadRoute(task))
            if (supplied.action == Intent.ACTION_SEND) {
                val text = supplied.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
                val ref = model.mirrors.fromSharedText(text)
                if (ref == null) model.notice("无法识别文库链接") else open(DocumentRoute(ref.path, ref.anchor))
            }
            // Resolving a shared link reads the mirrors on disk. Clear it only after that work finishes.
            request.compareAndSet(supplied, null)
        }
        // Android draws the starting window before DataStore is available. It persists
        // this theme by name, so keep the resource names stable across upgrades.
        LaunchedEffect(preferences.display) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                splashScreen.setSplashScreenTheme(when (preferences.display) {
                    DisplayMode.SYSTEM -> Resources.ID_NULL
                    DisplayMode.LIGHT -> R.style.LibraryLaunchLight
                    DisplayMode.DARK -> R.style.LibraryLaunchDark
                    DisplayMode.BLACK -> R.style.LibraryLaunchBlack
                })
            }
        }
        LibraryTheme(preferences) {
            val dark = LocalAppDark.current
            val motion = preferences.motion
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !dark
                    isAppearanceLightNavigationBars = !dark
                }
            }
            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                snackbarHost = { SnackbarHost(notices) },
                bottomBar = {
                    val index = tabs.indexOfFirst { it.first == current }
                    if (index >= 0) {
                        LibraryNavigation(tabs.map { it.second to it.third }, index) { target ->
                            val route = tabs[target].first
                            if (current != route) {
                                while (stack.size > 1) back()
                                if (route != CatalogRoute) open(route)
                            }
                        }
                    }
                }
            ) { padding ->
                SharedTransitionLayout {
                    CompositionLocalProvider(LocalBookTransition provides this) {
                        NavDisplay(
                            backStack = stack,
                            modifier = Modifier.padding(padding).consumeWindowInsets(padding),
                            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                            onBack = ::back,
                            transitionSpec = {
                                pageTransition(motion, back = false,
                                    from = initialState.entries.lastOrNull()?.metadata?.get(TAB_POSITION) as? Int,
                                    to = targetState.entries.lastOrNull()?.metadata?.get(TAB_POSITION) as? Int)
                            },
                            popTransitionSpec = {
                                pageTransition(motion, back = true,
                                    from = initialState.entries.lastOrNull()?.metadata?.get(TAB_POSITION) as? Int,
                                    to = targetState.entries.lastOrNull()?.metadata?.get(TAB_POSITION) as? Int)
                            },
                            predictivePopTransitionSpec = {
                                pageTransition(motion, back = true, tracking = true)
                            },
                            entryProvider = entryProvider {
                                entry<CatalogRoute>(metadata = mapOf(TAB_POSITION to 0)) {
                                    CatalogScreen(model, ::open, { open(SearchRoute()) }, { open(SettingsRoute()) })
                                }
                                entry<SearchRoute>(metadata = { route ->
                                    if (route.collection.isEmpty()) mapOf(TAB_POSITION to 1) else emptyMap()
                                }) { route ->
                                    SearchScreen(model, ::open, { open(SettingsRoute()) }, route.collection, route.title,
                                        back = if (route.collection.isEmpty()) null else ::back)
                                }
                                entry<ShelfRoute>(metadata = mapOf(TAB_POSITION to 2)) {
                                    ShelfScreen(model, ::open, { open(DownloadRoute(it)) }, { open(SettingsRoute()) })
                                }
                                entry<SettingsRoute> { route ->
                                    SettingsScreen(model, route.page, { open(SettingsRoute(it)) }, ::back, ::open)
                                }
                                entry<DownloadRoute> { route -> DownloadScreen(model, route.id, ::back, ::open) }
                                entry<OriginalPageRoute> { route -> OriginalPageScreen(route.address, ::back, model::notice) }
                                entry<DocumentRoute> { route ->
                                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                                        DocumentScreen(model, route, ::back, ::open, ::replace, ::openDirectory,
                                            settings = { open(SettingsRoute()) },
                                            download = { open(DownloadRoute(it)) },
                                            openOriginal = { open(OriginalPageRoute(it)) },
                                            searchCollection = { path, title -> open(SearchRoute(path, title)) })
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

fun openWebsite(context: Context, address: String): Boolean {
    val uri = address.toUri()
    if (uri.scheme !in setOf("https", "http") || uri.host.isNullOrBlank()) return false
    return try {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}

fun shareText(context: Context, text: String, title: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
    }, title))
}
