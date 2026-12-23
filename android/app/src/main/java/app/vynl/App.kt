package app.vynl

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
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
        val taste = remember(controller.libraryVersion) {
            val history = library.songs("history")
            val favorites = library.songs("favorites")
            ListeningTaste(history, favorites, (history + favorites).associate { it.id to library.playCount(it) })
        }
        var radio by remember { mutableStateOf<List<Shelf>>(emptyList()) }
        var artistReleases by remember { mutableStateOf<List<Card>>(emptyList()) }
        val newArtists = remember(taste, radio) { releaseArtists(taste, radio) }
        var releaseLoading by remember { mutableStateOf(false) }
        var loadedReleaseKey by remember { mutableStateOf<Triple<List<String>, Int, Int>?>(null) }
        LaunchedEffect(newArtists, ui.accountVersion, newReload, ui.tab) {
            val key = Triple(newArtists, ui.accountVersion, newReload)
            if (ui.tab != "new" || newArtists.isEmpty() || loadedReleaseKey == key) return@LaunchedEffect
            releaseLoading = true
            try {
                artistReleases = personalizedReleases(newArtists, connections.session)
                loadedReleaseKey = key
            } finally {
                releaseLoading = false
            }
        }
        val rankedNew = remember(newReleases, taste, radio) {
            when (val feed = newReleases) {
                is LoadState.Ready -> {
                    val cards = releaseRanking(feed.value.shelves.flatMap { it.entries }, taste, radio)
                    LoadState.Ready(feed.value.copy(shelves = listOf(Shelf(tr("new-releases"), cards))))
                }
                else -> feed
            }
        }
        LaunchedEffect(taste.seeds, homeReload) {
            radio = relatedMusic(taste.seeds)
        }
        val personalHome = remember(home, taste, radio) {
            val base = (home as? LoadState.Ready)?.value
            if (base != null || taste.seeds.isNotEmpty()) {
                LoadState.Ready(personalizeHome(base ?: CatalogPage(emptyList()), taste, radio))
            } else home
        }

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
                }
                ui.playlist != null -> ui.playlist = null
                ui.detailStack.isNotEmpty() -> ui.detailStack = ui.detailStack.dropLast(1)
                ui.libraryView != "main" -> ui.libraryView = "main"
                ui.tab != "home" -> ui.openTab("home")
                else -> activity.moveTaskToBack(true)
            }
        }

        BoxWithConstraints(Modifier.fillMaxSize().background(colors.bg)) {
            val heightPx = with(LocalDensity.current) { maxHeight.toPx() }.coerceAtLeast(1f)
            var playerOffset by remember { mutableFloatStateOf(1f) }
            var playerDragging by remember { mutableStateOf(false) }
            LaunchedEffect(ui.expanded, playerDragging) {
                if (!playerDragging) {
                    animate(
                        initialValue = playerOffset,
                        targetValue = if (ui.expanded) 0f else 1f,
                        animationSpec = spring(dampingRatio = 0.86f, stiffness = 290f),
                    ) { value, _ -> playerOffset = value.coerceIn(0f, 1f) }
                }
            }
            fun closePlayer() {
                ui.expanded = false
                playerDragging = false
            }
            LaunchedEffect(playerOffset == 1f, ui.expanded) {
                if (!ui.expanded && playerOffset == 1f) {
                    ui.panel = "art"
                    ui.fullLyrics = false
                }
            }
            MainShell(
                ui = ui,
                controller = controller,
                connections = connections,
                imports = imports,
                library = library,
                home = home,
                personalHome = personalHome,
                newReleases = rankedNew,
                artistReleases = artistReleases,
                releaseLoading = releaseLoading,
                onProfile = { ui.sheet = "profile" },
                onHomeReload = { homeReload++ },
                onNewReload = {
                    newReload++
                    homeReload++
                },
                onLoadMore = ::loadMoreHome,
                onOpenSearch = ::openSearch,
                onMiniDrag = { pixels ->
                    playerDragging = true
                    playerOffset = (1f - pixels / heightPx).coerceIn(0f, 1f)
                },
                onMiniDragEnd = { open ->
                    if (open) ui.openPlayer()
                    playerDragging = false
                },
            )

            if ((ui.expanded || playerOffset < 1f) && controller.state.song != null) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationY = heightPx * playerOffset }) {
                    NowPlaying(
                        ui = ui,
                        controller = controller,
                        onCollapse = ::closePlayer,
                        onVerticalDrag = { pixels ->
                            playerDragging = true
                            playerOffset = (pixels / heightPx).coerceIn(0f, 1f)
                        },
                        onVerticalDragEnd = { collapse ->
                            if (collapse) closePlayer() else playerDragging = false
                        },
                    )
                }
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
    personalHome: LoadState<CatalogPage>,
    newReleases: LoadState<CatalogPage>,
    artistReleases: List<Card>,
    releaseLoading: Boolean,
    onProfile: () -> Unit,
    onHomeReload: () -> Unit,
    onNewReload: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenSearch: (String) -> Unit,
    onMiniDrag: (Float) -> Unit,
    onMiniDragEnd: (Boolean) -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val hasSong = controller.state.song != null
    val route = MainRoute(ui.tab, ui.libraryView, ui.playlist, ui.detailStack)
    val savedScreens = rememberSaveableStateHolder()
    val latestBack by rememberUpdatedState {
        when {
            ui.playlist != null -> ui.playlist = null
            ui.detailStack.isNotEmpty() -> ui.detailStack = ui.detailStack.dropLast(1)
            ui.libraryView != "main" -> ui.libraryView = "main"
            ui.tab != "home" -> ui.openTab("home")
        }
    }
    Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = route,
            modifier = Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.position.x > 24.dp.toPx()) return@awaitEachGesture
                    var dx = 0f
                    var dy = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        dx += change.position.x - change.previousPosition.x
                        dy += change.position.y - change.previousPosition.y
                        if (dx > viewConfiguration.touchSlop && dx > kotlin.math.abs(dy)) change.consume()
                    }
                    if (dx > 70.dp.toPx() && dx > kotlin.math.abs(dy) * 1.4f) latestBack()
                }
            },
            transitionSpec = {
                val direction = if (targetState.depth > initialState.depth) 1
                    else if (targetState.depth < initialState.depth) -1
                    else if (targetState.tabIndex >= initialState.tabIndex) 1 else -1
                (slideInHorizontally(tween(330, easing = CubicBezierEasing(0.22f, 0.84f, 0.22f, 1f))) { direction * it / 3 } +
                    fadeIn(tween(260))) togetherWith
                    (slideOutHorizontally(tween(280)) { -direction * it / 4 } + fadeOut(tween(220)))
            },
            label = "navigation",
        ) { destination ->
            savedScreens.SaveableStateProvider(destination.key) {
                val playlist = destination.playlist
                val detail = destination.details.lastOrNull()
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
                    destination.tab == "new" -> NewScreen(
                        ui = ui,
                        newReleases = newReleases,
                        artistReleases = artistReleases,
                        releaseLoading = releaseLoading,
                        controller = controller,
                        connections = connections,
                        onProfile = onProfile,
                        onRefresh = onNewReload,
                    )
                    destination.tab == "library" && destination.libraryView != "main" -> LibraryCategoryScreen(
                        ui = ui,
                        key = destination.libraryView,
                        controller = controller,
                        library = library,
                        imports = imports,
                        home = home,
                        onBack = { ui.libraryView = "main" },
                        onSearchRequest = onOpenSearch,
                        onYmPlaylists = { connections.library() },
                        onImport = { imports.prompt() },
                    )
                    destination.tab == "library" -> LibraryScreen(
                        ui = ui,
                        controller = controller,
                        library = library,
                        onPlus = { ui.sheet = "add" },
                        onCategory = { ui.openLibraryView(it) },
                        onSearch = { ui.openTab("search") },
                    )
                    destination.tab == "search" -> SearchScreen(
                        ui = ui,
                        controller = controller,
                        connections = connections,
                        imports = imports,
                        home = home,
                        onProfile = onProfile,
                    )
                    else -> HomeScreen(
                        ui = ui,
                        home = personalHome,
                        controller = controller,
                        connections = connections,
                        library = library,
                        onProfile = onProfile,
                        onRefresh = onHomeReload,
                        onLoadMore = onLoadMore,
                        onOpenLiked = { title, songs ->
                            ui.openPlaylist(
                                PlaylistPage(
                                    title = title,
                                    owner = tr("app-name"),
                                    image = LIKED_SONGS_ART,
                                    tracks = songs,
                                ),
                            )
                        },
                    )
                }
            }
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
                MiniPlayer(ui, controller, onMiniDrag, onMiniDragEnd)
                Spacer(Modifier.height(8.dp))
            }
            TabDock(ui)
        }
    }
}


private data class MainRoute(
    val tab: String,
    val libraryView: String,
    val playlist: PlaylistPage?,
    val details: List<Card>,
) {
    val key get() = "$tab/$libraryView/${playlist?.let { System.identityHashCode(it) } ?: ""}/${details.joinToString("/") { it.target }}"
    val depth get() = details.size + (if (playlist != null || libraryView != "main") 1 else 0)
    val tabIndex get() = listOf("home", "new", "library", "search").indexOf(tab)
}
