package app.vynl

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import app.vynl.Core.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun VynlApp(
    activity: MainActivity,
    ui: UiState,
    controller: PlayerController,
    connections: Connections,
    imports: Imports,
    library: Library,
) {
    val light = ui.theme == "light"
    VynlTheme(light) {
        val colors = vcolors()
        val scope = rememberCoroutineScope()
        var home by remember { mutableStateOf<LoadState<CatalogPage>>(LoadState.Loading) }
        var newReleases by remember { mutableStateOf<LoadState<CatalogPage>>(LoadState.Loading) }
        var homeReload by remember { mutableIntStateOf(0) }
        var newReload by remember { mutableIntStateOf(0) }

        SideEffect {
            val window = activity.window
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = android.graphics.Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 29) {
                window.isNavigationBarContrastEnforced = false
            }
            val insets = WindowCompat.getInsetsController(window, window.decorView)
            val darkIcons = light && !ui.expanded
            insets.isAppearanceLightStatusBars = darkIcons
            insets.isAppearanceLightNavigationBars = darkIcons
        }

        LaunchedEffect(ui.accountVersion, homeReload) {
            home = LoadState.Loading
            home = runCatching { loadHomeFeed(connections) }.fold(
                onSuccess = { LoadState.Ready(it) },
                onFailure = { LoadState.Failed(it.message.orEmpty()) },
            )
        }
        LaunchedEffect(ui.accountVersion, newReload) {
            newReleases = LoadState.Loading
            newReleases = runCatching { loadNewFeed(connections) }.fold(
                onSuccess = { LoadState.Ready(it) },
                onFailure = { LoadState.Failed(it.message.orEmpty()) },
            )
        }
        LaunchedEffect(ui.expanded, controller.state.song) {
            if (ui.expanded && controller.state.song == null) {
                ui.expanded = false
                ui.panel = "art"
                ui.fullLyrics = false
            }
        }

        fun loadMoreHome() {
            val page = (home as? LoadState.Ready)?.value ?: return
            if (page.continuation.isBlank()) return
            scope.launch {
                val more = withContext(Dispatchers.IO) {
                    runCatching { Music.catalog("more:${page.continuation}", connections.session) }.getOrNull()
                }
                if (more != null) home = LoadState.Ready(page.append(more))
                else ui.showNotice(tr("offline"))
            }
        }

        fun openSearch(query: String) {
            ui.openTab("search")
            ui.searchText = query
            ui.searchSubmitted = query
            ui.searchRequest = query
        }

        BackHandler {
            when {
                ui.sheet != null -> ui.closeSheet()
                ui.expanded && ui.fullLyrics -> ui.fullLyrics = false
                ui.expanded && ui.panel != "art" -> {
                    ui.panel = "art"
                    ui.fullLyrics = false
                }
                ui.expanded -> {
                    ui.expanded = false
                    ui.panel = "art"
                    ui.fullLyrics = false
                }
                ui.playlist != null -> ui.playlist = null
                ui.detailStack.isNotEmpty() -> ui.detailStack = ui.detailStack.dropLast(1)
                ui.libraryView != "main" -> ui.libraryView = "main"
                ui.tab != "home" -> ui.openTab("home")
                else -> activity.moveTaskToBack(true)
            }
        }

        Box(Modifier.fillMaxSize().background(colors.bg)) {
            MainShell(
                ui = ui,
                controller = controller,
                connections = connections,
                imports = imports,
                library = library,
                home = home,
                newReleases = newReleases,
                onProfile = { ui.sheet = "profile" },
                onHomeReload = { homeReload++ },
                onNewReload = {
                    newReload++
                    homeReload++
                },
                onLoadMore = ::loadMoreHome,
                onOpenSearch = ::openSearch,
            )

            AnimatedVisibility(
                visible = ui.expanded && controller.state.song != null,
                enter = slideInVertically(
                    animationSpec = tween(
                        durationMillis = 420,
                        easing = CubicBezierEasing(0.22f, 0.84f, 0.22f, 1f),
                    ),
                ) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(
                    animationSpec = tween(durationMillis = 320, easing = CubicBezierEasing(0.35f, 0f, 0.22f, 1f)),
                ) { it } + fadeOut(tween(180)),
            ) {
                NowPlaying(
                    ui = ui,
                    controller = controller,
                    onCollapse = {
                        ui.expanded = false
                        ui.panel = "art"
                        ui.fullLyrics = false
                    },
                )
            }

            SheetHost(
                activity = activity,
                ui = ui,
                controller = controller,
                connections = connections,
                imports = imports,
                library = library,
            )

            NoticeHost(
                ui = ui,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = navigationBottom() + 149.dp),
            )
        }
    }
}

@Composable
private fun MainShell(
    ui: UiState,
    controller: PlayerController,
    connections: Connections,
    imports: Imports,
    library: Library,
    home: LoadState<CatalogPage>,
    newReleases: LoadState<CatalogPage>,
    onProfile: () -> Unit,
    onHomeReload: () -> Unit,
    onNewReload: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenSearch: (String) -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val hasSong = controller.state.song != null
    Box(Modifier.fillMaxSize()) {
        val playlist = ui.playlist
        val detail = ui.detailStack.lastOrNull()
        when {
            playlist != null -> PlaylistDetailScreen(
                ui = ui,
                page = playlist,
                controller = controller,
                onBack = { ui.playlist = null },
            )
            detail != null -> DetailScreen(
                ui = ui,
                card = detail,
                controller = controller,
                connections = connections,
                onBack = { ui.detailStack = ui.detailStack.dropLast(1) },
                onSearch = onOpenSearch,
                onOpenDetail = { ui.openDetail(it) },
            )
            ui.tab == "new" -> NewScreen(
                ui = ui,
                home = home,
                newReleases = newReleases,
                controller = controller,
                connections = connections,
                onProfile = onProfile,
                onRefresh = onNewReload,
                onSearchRequest = onOpenSearch,
            )
            ui.tab == "library" && ui.libraryView != "main" -> LibraryCategoryScreen(
                ui = ui,
                key = ui.libraryView,
                controller = controller,
                library = library,
                imports = imports,
                home = home,
                onBack = { ui.libraryView = "main" },
                onSearchRequest = onOpenSearch,
                onYmPlaylists = { connections.library() },
                onImport = { imports.prompt() },
            )
            ui.tab == "library" -> LibraryScreen(
                ui = ui,
                controller = controller,
                library = library,
                onPlus = { ui.sheet = "add" },
                onCategory = { ui.openLibraryView(it) },
                onSearch = { ui.openTab("search") },
            )
            ui.tab == "search" -> SearchScreen(
                ui = ui,
                controller = controller,
                connections = connections,
                imports = imports,
                home = home,
                onProfile = onProfile,
            )
            else -> HomeScreen(
                ui = ui,
                home = home,
                controller = controller,
                connections = connections,
                library = library,
                onProfile = onProfile,
                onRefresh = onHomeReload,
                onLoadMore = onLoadMore,
            )
        }

        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(176.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Transparent, colors.bg),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = edge)
                .padding(bottom = navigationBottom()),
        ) {
            if (hasSong) {
                MiniPlayer(ui, controller)
                Spacer(Modifier.height(8.dp))
            }
            TabDock(ui)
        }
    }
}
