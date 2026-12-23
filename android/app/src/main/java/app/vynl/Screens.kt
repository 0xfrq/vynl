package app.vynl

import app.vynl.Core.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed class LoadState<out T> {
    data object Loading : LoadState<Nothing>()
    data class Ready<T>(val value: T) : LoadState<T>()
    data class Failed(val message: String) : LoadState<Nothing>()
}

suspend fun loadHomeFeed(connections: Connections): CatalogPage = withContext(Dispatchers.IO) {
    val token = connections.session
    if (token != null) {
        val signed = runCatching { Music.catalog("home:", token) }.getOrNull()
        if (signed?.signed == true) return@withContext signed
        val personal = runCatching { connections.accountHome() }.getOrNull()
        if (personal != null && personal.shelves.isNotEmpty()) return@withContext personal
        if (signed != null) return@withContext signed
    }
    Music.catalog("home:")
}

suspend fun loadNewFeed(connections: Connections): CatalogPage = withContext(Dispatchers.IO) {
    val token = connections.session
    runCatching { Music.catalog("collection:FEmusic_new_releases_albums", token) }.getOrNull()
        ?: Music.catalog("collection:FEmusic_new_releases_albums")
}

@Composable
fun LoadingBlock() {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 72.dp),
        contentAlignment = Alignment.Center,
    ) {
        Spinner(24.dp, vcolors().secondary)
    }
}

@Composable
fun ErrorBlock(onRetry: () -> Unit) {
    val colors = vcolors()
    EmptyState(
        title = tr("offline"),
        body = "",
        actionLabel = tr("retry"),
        onAction = onRetry,
    )
}

private fun kicker(card: Card, index: Int): String {
    return when {
        card.title.contains("mix", true) || card.byline.contains("vynl", true) -> tr("made-for-you")
        index == 0 -> tr("new-release")
        else -> tr("featured-album")
    }
}

@Composable
private fun ProfileHeader(connections: Connections, ui: UiState, onProfile: () -> Unit) {
    TopHeader(tr("home")) {
        AvatarView(connections, ui, onClick = onProfile, contentLabel = tr("account"))
    }
}

fun playCard(shelf: Shelf, card: Card, controller: PlayerController) {
    val songs = shelf.entries.mapNotNull { it.track }
    if (songs.isEmpty()) return
    val at = card.track?.let { song -> songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0) } ?: 0
    controller.play(songs, at)
}

@Composable
fun HomeScreen(
    ui: UiState,
    home: LoadState<CatalogPage>,
    controller: PlayerController,
    connections: Connections,
    library: Library,
    onProfile: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val tileWidth = (available - 26.dp) / 2.1f
    val featureWidth = available * 0.682f
    val top = statusTop() + 17.dp
    val bottom = 154.dp + navigationBottom()
    val libraryVersion = controller.libraryVersion
    val history = remember(libraryVersion) { library.songs("history") }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top, bottom = bottom),
    ) {
        item {
            Box(Modifier.padding(horizontal = edge)) {
                TopHeader(tr("home")) {
                    AvatarView(connections, ui, onClick = onProfile, contentLabel = tr("account"))
                }
            }
        }
        when (home) {
            is LoadState.Loading -> item { LoadingBlock() }
            is LoadState.Failed -> item {
                Box(Modifier.padding(horizontal = edge)) { ErrorBlock(onRefresh) }
            }
            is LoadState.Ready -> {
                val page = home.value
                val shelves = page.shelves
                if (shelves.isEmpty()) {
                    item {
                        Box(Modifier.padding(horizontal = edge)) {
                            EmptyState(
                                title = tr("no-home"),
                                body = "",
                                actionLabel = tr("retry"),
                                onAction = onRefresh,
                            )
                        }
                    }
                }
                val first = shelves.firstOrNull()
                if (first != null && first.entries.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(
                                first.title.ifBlank { tr("top-picks") },
                                plain = true,
                                showChevron = false,
                            )
                        }
                    }
                    item {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(first.entries) { index, card ->
                                FeatureCard(
                                    card = card,
                                    kicker = kicker(card, index),
                                    modifier = Modifier.width(featureWidth),
                                    onOpen = {
                                        val song = card.track
                                        if (song != null) playCard(first, card, controller)
                                        else ui.openDetail(card)
                                    },
                                    onPlay = { playCard(first, card, controller) },
                                )
                            }
                        }
                    }
                }
                if (history.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(tr("history"), onClick = { ui.openLibraryView("history") })
                        }
                    }
                    item {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(history.take(8)) { index, song ->
                                SquareTile(
                                    card = Card.song(song),
                                    modifier = Modifier.width(tileWidth),
                                    onClick = { controller.play(history, index) },
                                )
                            }
                        }
                    }
                }
                val rest = if (first == null) shelves else shelves.drop(1)
                for (shelf in rest) {
                    if (shelf.entries.isEmpty()) continue
                    item(key = "title-${shelf.title}-${shelf.entries.first().title}") {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(
                                shelf.title.ifBlank { tr("made-for-you") },
                                plain = true,
                                showChevron = false,
                            )
                        }
                    }
                    val allSongs = shelf.entries.all { it.track != null }
                    if (allSongs) {
                        item(key = "songs-${shelf.title}-${shelf.entries.first().title}") {
                            val songs = shelf.songs
                            Column(Modifier.padding(horizontal = edge)) {
                                songs.forEachIndexed { index, song ->
                                    SongRow(
                                        song = song,
                                        current = controller.state.song?.id == song.id,
                                        playing = controller.state.playing,
                                        favorite = song.id in controller.favorites,
                                        showSeparator = index < songs.lastIndex,
                                        onClick = { controller.play(songs, index) },
                                        onMore = {
                                            ui.sheetSong = song
                                            ui.sheet = "options"
                                        },
                                    )
                                }
                            }
                        }
                    } else {
                        item(key = "rail-${shelf.title}-${shelf.entries.first().title}") {
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = edge),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                itemsIndexed(shelf.entries) { _, card ->
                                    SquareTile(
                                        card = card,
                                        modifier = Modifier.width(tileWidth),
                                        onClick = {
                                            val song = card.track
                                            if (song != null) playCard(shelf, card, controller)
                                            else ui.openDetail(card)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                if (page.continuation.isNotBlank()) {
                    item {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 24.dp, bottom = 8.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            VText(
                                tr("load-more"),
                                size = 16.sp,
                                weight = 600,
                                color = colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(24.dp))
                                    .clickable(onClick = onLoadMore)
                                    .padding(horizontal = 18.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NewScreen(
    ui: UiState,
    home: LoadState<CatalogPage>,
    newReleases: LoadState<CatalogPage>,
    controller: PlayerController,
    connections: Connections,
    onProfile: () -> Unit,
    onRefresh: () -> Unit,
    onSearchRequest: (String) -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val featureWidth = available * 0.682f
    val top = statusTop() + 17.dp
    val bottom = 154.dp + navigationBottom()
    val homePage = (home as? LoadState.Ready)?.value
    val songs = remember(homePage) {
        val preferred = homePage?.shelves.orEmpty().filter { shelf ->
            val title = shelf.title.lowercase()
            title.contains("new") || title.contains("trend") || title.contains("recent")
        }
        val source = if (preferred.isNotEmpty()) preferred else homePage?.shelves.orEmpty()
        source.flatMap { it.entries.mapNotNull { card -> card.track } }
            .distinctBy { it.id }
            .take(9)
    }
    val artistCards = remember(homePage) {
        homePage?.shelves.orEmpty().flatMap { it.entries }.filter { it.artist }.distinctBy { it.title }.take(8)
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top, bottom = bottom),
    ) {
        item {
            Box(Modifier.padding(horizontal = edge)) {
                TopHeader(tr("new")) {
                    AvatarView(connections, ui, onClick = onProfile, contentLabel = tr("account"))
                }
            }
        }
        when (newReleases) {
            is LoadState.Loading -> item { LoadingBlock() }
            is LoadState.Failed -> item {
                Box(Modifier.padding(horizontal = edge)) { ErrorBlock(onRefresh) }
            }
            is LoadState.Ready -> {
                val page = newReleases.value
                val cards = page.shelves.flatMap { it.entries }.distinctBy { it.target.ifEmpty { it.title } }
                val features = cards.take(5)
                val albums = cards.drop(5).ifEmpty { cards }.take(8)
                if (features.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(tr("new-releases"), plain = true, showChevron = false)
                        }
                    }
                    item {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(features) { _, card ->
                                FeatureCard(
                                    card = card,
                                    kicker = tr("new-release"),
                                    modifier = Modifier.width(featureWidth),
                                    onOpen = {
                                        val song = card.track
                                        if (song != null) controller.play(listOf(song), 0)
                                        else ui.openDetail(card)
                                    },
                                    onPlay = {
                                        val song = card.track
                                        if (song != null) controller.play(listOf(song), 0)
                                    },
                                )
                            }
                        }
                    }
                }
                if (songs.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(tr("new-songs"), plain = true, showChevron = false)
                        }
                    }
                    item {
                        val columnWidth = available * 0.92f
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = edge),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(songs.chunked(3)) { columnSongs ->
                                Column(Modifier.width(columnWidth)) {
                                    columnSongs.forEachIndexed { index, song ->
                                        SongRow(
                                            song = song,
                                            current = controller.state.song?.id == song.id,
                                            playing = controller.state.playing,
                                            favorite = song.id in controller.favorites,
                                            showSeparator = index < columnSongs.lastIndex,
                                            onClick = {
                                                val at = songs.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                                                controller.play(songs, at)
                                            },
                                            onMore = {
                                                ui.sheetSong = song
                                                ui.sheet = "options"
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (albums.isNotEmpty()) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            SectionTitle(tr("featured-albums"), plain = true, showChevron = false)
                        }
                    }
                    item {
                        Box(Modifier.padding(horizontal = edge)) {
                            TileGrid(
                                cards = albums,
                                onCard = { card ->
                                    val song = card.track
                                    if (song != null) controller.play(listOf(song), 0) else ui.openDetail(card)
                                },
                            )
                        }
                    }
                }
            }
        }
        if (artistCards.isNotEmpty()) {
            item {
                Column(Modifier.padding(horizontal = edge)) {
                    SectionTitle(tr("artists"), plain = true, showChevron = false)
                }
            }
            item {
                val tileWidth = (available - 26.dp) / 2.1f
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = edge),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(artistCards) { card ->
                        SquareTile(
                            card = card,
                            modifier = Modifier.width(tileWidth),
                            round = true,
                            onClick = { onSearchRequest(card.title) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TileGrid(
    cards: List<Card>,
    modifier: Modifier = Modifier,
    onCard: (Card) -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(17.dp)) {
        for (row in cards.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (card in row) {
                    Box(Modifier.weight(1f)) {
                        SquareTile(card = card, onClick = { onCard(card) })
                    }
                }
                if (row.size == 1) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
fun LibraryScreen(
    ui: UiState,
    controller: PlayerController,
    library: Library,
    onPlus: () -> Unit,
    onCategory: (String) -> Unit,
    onSearch: () -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val tileWidth = (available - 12.dp) / 2f
    val top = statusTop() + 17.dp
    val bottom = 154.dp + navigationBottom()
    val version = controller.libraryVersion + ui.libraryVersion
    val history = remember(version) { library.songs("history") }
    val favorites = remember(version) { library.songs("favorites") }
    val hasMusic = history.isNotEmpty() || favorites.isNotEmpty()

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = top, bottom = bottom),
    ) {
        item {
            Box(Modifier.padding(horizontal = edge)) {
                TopHeader(tr("library")) {
                    FieldCircleButton(
                        icon = "plus",
                        label = tr("add-to-library"),
                        onClick = onPlus,
                    )
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = edge)) {
                ActionRow(tr("playlists"), "playlist") { onCategory("playlists") }
                ActionRow(tr("artists"), "artist") { onCategory("artists") }
                ActionRow(tr("albums"), "albums") { onCategory("albums") }
                ActionRow(tr("songs"), "songs") { onCategory("songs") }
                ActionRow(tr("genres"), "new") { onCategory("genres") }
            }
        }
        if (hasMusic) {
            item {
                Column(Modifier.padding(horizontal = edge)) {
                    SectionTitle(tr("history"), onClick = { onCategory("history") })
                }
            }
            item {
                val cards = history.take(4).map { Card.song(it) }
                Box(Modifier.padding(horizontal = edge)) {
                    Column(verticalArrangement = Arrangement.spacedBy(17.dp)) {
                        for (row in cards.chunked(2)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                for (card in row) {
                                    val song = card.track ?: continue
                                    SquareTile(
                                        card = card,
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            val at = history.indexOfFirst { it.id == song.id }.coerceAtLeast(0)
                                            controller.play(history, at)
                                        },
                                    )
                                }
                                if (row.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        } else {
            item {
                EmptyState(
                    title = tr("no-music"),
                    body = tr("no-music-body"),
                    actionLabel = tr("search-music"),
                    onAction = onSearch,
                    modifier = Modifier.padding(horizontal = edge),
                )
            }
        }
    }
}

@Composable
private fun NestedBar(title: String, onBack: () -> Unit) {
    val colors = vcolors()
    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = edge())
            .padding(top = statusTop() + 8.dp, bottom = 8.dp)
            .height(44.dp),
    ) {
        GlassCircleButton(
            icon = "back",
            label = tr("back"),
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart),
        )
        VText(
            title,
            size = 16.sp,
            weight = 600,
            letterSpacing = (-0.35).sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center),
        )
    }
}

@Composable
fun LibraryCategoryScreen(
    ui: UiState,
    key: String,
    controller: PlayerController,
    library: Library,
    imports: Imports,
    home: LoadState<CatalogPage>,
    onBack: () -> Unit,
    onSearchRequest: (String) -> Unit,
    onYmPlaylists: () -> Unit,
    onImport: () -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val version = controller.libraryVersion + ui.libraryVersion + ui.importVersion
    val favorites = remember(version) { library.songs("favorites") }
    val history = remember(version) { library.songs("history") }
    val summaries = remember(ui.importVersion) { imports.summaries() }
    val title = when (key) {
        "playlists" -> tr("playlists")
        "artists" -> tr("artists")
        "albums" -> tr("albums")
        "songs" -> tr("songs")
        "genres" -> tr("genres")
        "history" -> tr("history")
        else -> tr("library")
    }
    Column(Modifier.fillMaxSize()) {
        NestedBar(title, onBack)
        when (key) {
            "songs" -> {
                val songs = (favorites + history).distinctBy { it.id }
                SongListPage(
                    title = tr("songs"),
                    songs = songs,
                    controller = controller,
                    ui = ui,
                    emptyTitle = tr("empty-liked"),
                    modifier = Modifier.weight(1f),
                )
            }
            "history" -> {
                SongListPage(
                    title = tr("history"),
                    songs = history,
                    controller = controller,
                    ui = ui,
                    emptyTitle = tr("empty-history"),
                    modifier = Modifier.weight(1f),
                )
            }
            "playlists" -> {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = 8.dp,
                        bottom = 40.dp + navigationBottom(),
                    ),
                ) {
                    item {
                        Column(Modifier.padding(horizontal = edge)) {
                            ActionRow(tr("open-playlists"), "playlist", onClick = onYmPlaylists)
                            ActionRow(tr("import-spotify"), "download", onClick = onImport)
                        }
                    }
                    if (summaries.isEmpty()) {
                        item {
                            EmptyState(
                                title = tr("no-music"),
                                body = tr("library-local"),
                                modifier = Modifier.padding(horizontal = edge),
                            )
                        }
                    } else {
                        items(summaries, key = { it.key }) { summary ->
                            ImportSummaryRow(summary, onClick = { imports.openImport(summary.key) })
                        }
                    }
                }
            }
            "artists" -> {
                val page = (home as? LoadState.Ready)?.value
                val cards = remember(page) {
                    page?.shelves.orEmpty().flatMap { it.entries }.filter { it.artist }
                        .distinctBy { it.title }
                }
                if (page == null) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { LoadingBlock() }
                } else if (cards.isEmpty()) {
                    EmptyState(tr("empty"), "", modifier = Modifier.padding(horizontal = edge))
                } else {
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp + navigationBottom()),
                    ) {
                        item {
                            Box(Modifier.padding(horizontal = edge)) {
                                TileGrid(cards) { card -> onSearchRequest(card.title) }
                            }
                        }
                    }
                }
            }
            "albums" -> {
                val page = (home as? LoadState.Ready)?.value
                val cards = remember(page) {
                    page?.shelves.orEmpty().flatMap { it.entries }
                        .filter { !it.artist && it.target.isNotBlank() }
                        .distinctBy { it.target.ifEmpty { it.title } }
                }
                if (page == null) {
                    Box(Modifier.weight(1f).fillMaxWidth()) { LoadingBlock() }
                } else if (cards.isEmpty()) {
                    EmptyState(tr("empty"), "", modifier = Modifier.padding(horizontal = edge))
                } else {
                    LazyColumn(
                        Modifier.weight(1f),
                        contentPadding = PaddingValues(top = 12.dp, bottom = 40.dp + navigationBottom()),
                    ) {
                        item {
                            Box(Modifier.padding(horizontal = edge)) {
                                TileGrid(cards) { card -> ui.openDetail(card) }
                            }
                        }
                    }
                }
            }
            "genres" -> {
                val categories = categoryItems((home as? LoadState.Ready)?.value)
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = edge)
                        .padding(top = 12.dp, bottom = 40.dp + navigationBottom()),
                ) {
                    CategoryGrid(categories) { item ->
                        onSearchRequest(item.query)
                    }
                }
            }
            else -> Box(Modifier.weight(1f)) { LoadingBlock() }
        }
    }
}

@Composable
fun ImportSummaryRow(summary: Imports.Summary, onClick: () -> Unit) {
    val colors = vcolors()
    val edge = edge()
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = edge)
                .height(66.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(summary.cover, Modifier.size(47.dp), corner = 6.dp, side = 160)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                VText(
                    summary.title,
                    size = 16.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                VText(
                    "${tr("spotify")} · ${summary.count}/${summary.total} ${tr("import-songs")}",
                    size = 14.sp,
                    color = colors.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            VIcon("chevron", 14.dp, colors.secondary)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = edge, vertical = 0.dp)
                .height(0.5.dp)
                .background(colors.sep),
        )
    }
}

@Composable
fun SongListPage(
    title: String,
    songs: List<Song>,
    controller: PlayerController,
    ui: UiState,
    emptyTitle: String,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    val edge = edge()
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 0.dp, bottom = 40.dp + navigationBottom()),
    ) {
        item {
            Column(Modifier.padding(horizontal = edge)) {
                VText(
                    title,
                    size = h1Size(),
                    weight = 735,
                    letterSpacing = (-1.35).sp,
                    lineHeight = h1Size() * 1.15f,
                )
                if (songs.isNotEmpty()) {
                    Spacer(Modifier.height(20.dp))
                    PlayPair(
                        onPlay = { controller.play(songs, 0) },
                        onShuffle = { controller.play(songs, 0, shuffle = true) },
                    )
                    Spacer(Modifier.height(18.dp))
                }
            }
        }
        if (songs.isEmpty()) {
            item {
                EmptyState(emptyTitle, "", modifier = Modifier.padding(horizontal = edge))
            }
        } else {
            itemsIndexed(songs, key = { i, song -> "$i-${song.id}" }) { index, song ->
                Box(Modifier.padding(horizontal = edge)) {
                    SongRow(
                        song = song,
                        current = controller.state.song?.id == song.id,
                        playing = controller.state.playing,
                        favorite = song.id in controller.favorites,
                        showSeparator = index < songs.lastIndex,
                        onClick = { controller.play(songs, index) },
                        onMore = {
                            ui.sheetSong = song
                            ui.sheet = "options"
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchCardRow(card: Card, onClick: () -> Unit) {
    val colors = vcolors()
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(62.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(card.image, Modifier.size(47.dp), corner = 6.dp, circle = card.artist, side = 160)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                VText(
                    card.title,
                    size = 16.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (card.byline.isNotBlank()) {
                    VText(
                        card.byline,
                        size = 14.sp,
                        color = colors.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            VIcon("chevron", 14.dp, colors.secondary)
            Spacer(Modifier.width(6.dp))
        }
        Box(Modifier.fillMaxWidth().padding(start = 59.dp).height(0.5.dp).background(colors.sep))
    }
}

@Composable
fun ShelfBlock(
    shelf: Shelf,
    controller: PlayerController,
    ui: UiState,
    numbered: Boolean = false,
    cardsAsRows: Boolean = false,
    showTitle: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    val edge = edge()
    val entries = shelf.entries
    if (entries.isEmpty()) return
    val songs = entries.mapNotNull { it.track }
    if (showTitle && shelf.title.isNotBlank()) {
        Column(Modifier.padding(horizontal = edge)) {
            SectionTitle(shelf.title, plain = true, showChevron = false)
        }
    }
    if (songs.size == entries.size) {
        Column(modifier.padding(horizontal = edge)) {
            songs.forEachIndexed { index, song ->
                SongRow(
                    song = song,
                    number = if (numbered) index + 1 else null,
                    current = controller.state.song?.id == song.id,
                    playing = controller.state.playing,
                    favorite = song.id in controller.favorites,
                    showSeparator = true,
                    onClick = { controller.play(songs, index) },
                    onMore = {
                        ui.sheetSong = song
                        ui.sheet = "options"
                    },
                )
            }
        }
    } else if (cardsAsRows) {
        Column(Modifier.padding(horizontal = edge)) {
            entries.forEach { card ->
                SearchCardRow(card) {
                    val track = card.track
                    if (track != null) {
                        val at = songs.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                        controller.play(songs, at)
                    } else {
                        ui.openDetail(card)
                    }
                }
            }
        }
    } else {
        Box(Modifier.padding(horizontal = edge)) {
            TileGrid(entries) { card ->
                val track = card.track
                if (track != null) {
                    val at = songs.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
                    controller.play(songs, at)
                } else {
                    ui.openDetail(card)
                }
            }
        }
    }
}

data class CategoryItem(
    val label: String,
    val query: String,
    val image: String,
    val colors: List<Color>,
)

private val categoryPalettes = listOf(
    listOf(Color(0xFFBE3547), Color(0xFF3D0E18)),
    listOf(Color(0xFF1E5A94), Color(0xFF0B1B33)),
    listOf(Color(0xFFD2782B), Color(0xFF3E1C07)),
    listOf(Color(0xFF714684), Color(0xFF1D1029)),
    listOf(Color(0xFFB64A90), Color(0xFF36112B)),
    listOf(Color(0xFF3C8A63), Color(0xFF0C2C20)),
    listOf(Color(0xFF496C9E), Color(0xFF111E33)),
    listOf(Color(0xFF8C6E3A), Color(0xFF2B1F0C)),
)

@Composable
fun categoryItems(home: CatalogPage?): List<CategoryItem> {
    val images = remember(home) {
        home?.shelves.orEmpty().flatMap { it.entries }
            .map { it.image }
            .filter { it.startsWith("https://") }
            .distinct()
    }
    val specs = listOf(
        "cat-pop" to "Pop",
        "cat-hiphop" to "Hip-Hop",
        "cat-rnb" to "R&B",
        "cat-indie" to "Indie Pop",
        "cat-electronic" to "Electronic",
        "cat-acoustic" to "Acoustic",
        "cat-chill" to "Chill",
        "cat-focus" to "Focus",
    )
    return specs.mapIndexed { index, (key, query) ->
        CategoryItem(
            label = tr(key),
            query = query,
            image = if (images.isEmpty()) "" else images[index % images.size],
            colors = categoryPalettes[index % categoryPalettes.size],
        )
    }
}

@Composable
fun CategoryGrid(
    items: List<CategoryItem>,
    modifier: Modifier = Modifier,
    onPick: (CategoryItem) -> Unit,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in items.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (item in row) {
                    Box(
                        Modifier
                            .weight(1f)
                            .aspectRatio(1.58f)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(item) },
                    ) {
                        if (item.image.isNotBlank()) {
                            Artwork(item.image, Modifier.fillMaxSize(), corner = 12.dp, side = 384)
                        } else {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(Brush.linearGradient(item.colors)),
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                                        start = Offset(100f, 100f),
                                        end = Offset(0f, 360f),
                                    ),
                                ),
                        )
                        VText(
                            item.label,
                            size = 18.sp,
                            weight = 700,
                            color = Color.White,
                            letterSpacing = (-0.65).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 12.dp, end = 8.dp, bottom = 11.dp),
                        )
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
fun SearchScreen(
    ui: UiState,
    controller: PlayerController,
    connections: Connections,
    imports: Imports,
    home: LoadState<CatalogPage>,
    onProfile: () -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val top = statusTop() + 17.dp
    val bottom = 154.dp + navigationBottom()
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var results by remember { mutableStateOf<LoadState<CatalogPage>?>(null) }
    var suggestionsFor by remember { mutableStateOf("") }
    var resultsFor by remember { mutableStateOf("") }
    val token = connections.session
    val version = ui.accountVersion
    val homePage = (home as? LoadState.Ready)?.value

    fun submit() {
        val query = ui.searchText.trim()
        focusManager.clearFocus()
        if (query.isEmpty()) {
            ui.searchSubmitted = ""
            results = null
            return
        }
        if (SpotifyImport.id(query) != null) {
            imports.prompt(query)
            return
        }
        ui.searchSubmitted = query
    }

    LaunchedEffect(ui.searchRequest) {
        val request = ui.searchRequest ?: return@LaunchedEffect
        ui.searchRequest = null
        ui.searchText = request
        val isLink = youtubeLink(request) != null
        if (isLink) {
            ui.searchSubmitted = request
        } else {
            ui.searchSubmitted = request
        }
    }

    LaunchedEffect(ui.searchText) {
        val query = ui.searchText.trim()
        if (query.length < 2 || query == ui.searchSubmitted || youtubeLink(query) != null ||
            SpotifyImport.id(query) != null
        ) {
            suggestions = emptyList()
            suggestionsFor = ""
            return@LaunchedEffect
        }
        delay(260)
        runCatching {
            withContext(Dispatchers.IO) { Music.catalog("suggest:$query", token) }
        }.onSuccess { page ->
            if (ui.searchText.trim() == query) {
                suggestions = page.suggestions.take(7)
                suggestionsFor = query
            }
        }
    }

    LaunchedEffect(ui.searchSubmitted, ui.searchFilter, version) {
        val query = ui.searchSubmitted.trim()
        if (query.isEmpty()) {
            results = null
            resultsFor = ""
            return@LaunchedEffect
        }
        results = LoadState.Loading
        val loaded = runCatching {
            withContext(Dispatchers.IO) {
                if (youtubeLink(query) != null) {
                    CatalogPage.tracks(Music.browse("search:$query"))
                } else {
                    Music.catalog("lookup:${ui.searchFilter}:$query", connections.session)
                }
            }
        }
        results = loaded.fold(
            onSuccess = { LoadState.Ready(it) },
            onFailure = { LoadState.Failed(it.message.orEmpty()) },
        )
        resultsFor = query
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(top = top, bottom = bottom),
    ) {
        Box(Modifier.padding(horizontal = edge)) {
            TopHeader(tr("search")) {
                AvatarView(connections, ui, onClick = onProfile, contentLabel = tr("account"))
            }
        }
        Row(
            Modifier
                .padding(horizontal = edge)
                .fillMaxWidth()
                .height(43.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(colors.field)
                .then(
                    if (focused) Modifier.border(2.dp, colors.accent, RoundedCornerShape(14.dp))
                    else Modifier,
                )
                .padding(start = 10.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VIcon("search", 20.dp, colors.secondary)
            Spacer(Modifier.width(7.dp))
            BasicTextField(
                value = ui.searchText,
                onValueChange = { ui.searchText = it },
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { focused = it.isFocused },
                singleLine = true,
                textStyle = TextStyle(
                    color = colors.fg,
                    fontSize = 16.sp,
                    letterSpacing = (-0.3).sp,
                ),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { submit() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (ui.searchText.isEmpty()) {
                            VText(
                                tr("search-hint"),
                                size = 16.sp,
                                color = colors.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (ui.searchText.isNotEmpty()) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clickable {
                            ui.searchText = ""
                            ui.searchSubmitted = ""
                            results = null
                            suggestions = emptyList()
                            focused = true
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(19.dp)
                            .clip(CircleShape)
                            .background(colors.secondary),
                        contentAlignment = Alignment.Center,
                    ) {
                        VIcon("close", 11.dp, colors.bg)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        if (ui.searchText.isNotBlank() && ui.searchText.trim() != ui.searchSubmitted &&
            suggestions.isNotEmpty() && suggestionsFor == ui.searchText.trim()
        ) {
            Column(Modifier.padding(horizontal = edge)) {
                Spacer(Modifier.height(4.dp))
                suggestions.forEach { suggestion ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .clickable {
                                ui.searchText = suggestion
                                ui.searchSubmitted = suggestion
                                suggestions = emptyList()
                                focusManager.clearFocus()
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        VIcon("search", 18.dp, colors.secondary)
                        Spacer(Modifier.width(14.dp))
                        VText(
                            suggestion,
                            size = 18.sp,
                            letterSpacing = (-0.4).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (ui.searchSubmitted.isBlank()) {
            Column(Modifier.padding(horizontal = edge)) {
                SectionTitle(tr("browse-categories"), plain = true, showChevron = false)
                CategoryGrid(categoryItems(homePage)) { item ->
                    ui.searchText = item.query
                    ui.searchSubmitted = item.query
                }
            }
        } else {
            val filters = listOf("all", "songs", "albums", "artists", "playlists", "community", "videos")
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = edge),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (filter in filters) {
                    val active = ui.searchFilter == filter
                    val background = if (active) colors.fg else colors.field
                    val foreground = if (active) colors.bg else colors.fg
                    VText(
                        tr(filter),
                        size = 14.sp,
                        weight = 560,
                        color = foreground,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(background)
                            .clickable { ui.searchFilter = filter }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            val state = results
            if (state != null && resultsFor == ui.searchSubmitted.trim()) {
                when (state) {
                    is LoadState.Loading -> LoadingBlock()
                    is LoadState.Failed -> Box(Modifier.padding(horizontal = edge)) {
                        EmptyState(tr("offline"), "", tr("retry"), { ui.searchFilter = ui.searchFilter })
                    }
                    is LoadState.Ready -> {
                        val page = state.value
                        val hasItems = page.shelves.any { it.entries.isNotEmpty() }
                        if (!hasItems) {
                            EmptyState(tr("no-results"), tr("empty"), modifier = Modifier.padding(horizontal = edge))
                        } else {
                            Column(Modifier.padding(horizontal = edge)) {
                                SectionTitle(tr("top-results"), plain = true, showChevron = false)
                            }
                            if (youtubeLink(ui.searchSubmitted) == null) {
                                for (shelf in page.shelves) {
                                    if (shelf.entries.isEmpty()) continue
                                    ShelfBlock(
                                        shelf = shelf,
                                        controller = controller,
                                        ui = ui,
                                        cardsAsRows = true,
                                        showTitle = shelf.title.isNotBlank(),
                                        modifier = Modifier,
                                    )
                                }
                            } else {
                                for (shelf in page.shelves) {
                                    if (shelf.entries.isEmpty()) continue
                                    ShelfBlock(
                                        shelf = shelf,
                                        controller = controller,
                                        ui = ui,
                                        cardsAsRows = true,
                                        showTitle = false,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LoadingBlock()
            }
        }
    }
}

@Composable
fun DetailScreen(
    ui: UiState,
    card: Card,
    controller: PlayerController,
    connections: Connections,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onOpenDetail: (Card) -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val artSize = (available * 0.68f).coerceAtMost(285.dp)
    var state by remember(card.target) { mutableStateOf<LoadState<CatalogPage>>(LoadState.Loading) }
    var reload by remember(card.target) { mutableIntStateOf(0) }
    var loadingMore by remember(card.target) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val token = connections.session
    val version = ui.accountVersion

    LaunchedEffect(card.target, version, reload) {
        state = LoadState.Loading
        if (card.target.isBlank()) {
            state = LoadState.Failed("")
            return@LaunchedEffect
        }
        state = runCatching {
            withContext(Dispatchers.IO) { Music.catalog("collection:${card.target}", token) }
        }.fold(
            onSuccess = { LoadState.Ready(it) },
            onFailure = { LoadState.Failed(it.message.orEmpty()) },
        )
    }

    Column(Modifier.fillMaxSize()) {
        NestedBar(card.title, onBack)
        when (val current = state) {
            is LoadState.Loading -> Box(Modifier.weight(1f)) { LoadingBlock() }
            is LoadState.Failed -> Box(Modifier.weight(1f)) {
                EmptyState(
                    title = tr("offline"),
                    body = "",
                    actionLabel = tr("retry"),
                    onAction = { reload++ },
                    modifier = Modifier.padding(horizontal = edge),
                )
            }
            is LoadState.Ready -> {
                val page = current.value
                val main = page.shelves.firstOrNull { shelf -> shelf.entries.any { it.track != null } }
                val songs = main?.entries?.mapNotNull { it.track }.orEmpty()
                val allSongs = page.shelves.flatMap { it.entries.mapNotNull { it.track } }
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 40.dp + navigationBottom()),
                ) {
                    item {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = edge),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Spacer(Modifier.height(8.dp))
                            Artwork(
                                card.image,
                                Modifier.size(artSize),
                                corner = 12.dp,
                                circle = card.artist,
                                side = 1080,
                            )
                            Spacer(Modifier.height(18.dp))
                            VText(
                                card.title,
                                size = 23.sp,
                                weight = 700,
                                letterSpacing = (-0.75).sp,
                                lineHeight = 27.sp,
                                textAlign = TextAlign.Center,
                            )
                            if (card.byline.isNotBlank()) {
                                Spacer(Modifier.height(3.dp))
                                VText(
                                    card.byline + if (card.byline.isNotBlank()) " ›" else "",
                                    size = 20.sp,
                                    weight = 500,
                                    color = colors.accent,
                                    letterSpacing = (-0.58).sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { onSearch(card.byline) },
                                )
                            }
                            if (allSongs.isNotEmpty()) {
                                Spacer(Modifier.height(21.dp))
                                PlayPair(
                                    onPlay = { controller.play(allSongs, 0) },
                                    onShuffle = { controller.play(allSongs, 0, shuffle = true) },
                                )
                                Spacer(Modifier.height(18.dp))
                            }
                        }
                    }
                    if (main != null && songs.isNotEmpty()) {
                        itemsIndexed(songs, key = { i, song -> "$i-${song.id}" }) { index, song ->
                            Box(Modifier.padding(horizontal = edge)) {
                                SongRow(
                                    song = song,
                                    number = index + 1,
                                    current = controller.state.song?.id == song.id,
                                    playing = controller.state.playing,
                                    favorite = song.id in controller.favorites,
                                    showSeparator = true,
                                    onClick = { controller.play(songs, index) },
                                    onMore = {
                                        ui.sheetSong = song
                                        ui.sheet = "options"
                                    },
                                )
                            }
                        }
                        item {
                            Box(Modifier.padding(horizontal = edge, vertical = 13.dp)) {
                                VText(
                                    "${songs.size} ${tr("songs").lowercase()}",
                                    size = 14.sp,
                                    color = colors.secondary,
                                )
                            }
                        }
                    }
                    for (shelf in page.shelves) {
                        if (shelf === main || shelf.entries.isEmpty()) continue
                        item(key = "shelf-${shelf.title}-${shelf.entries.first().title}") {
                            ShelfBlock(
                                shelf = shelf,
                                controller = controller,
                                ui = ui,
                                cardsAsRows = false,
                                showTitle = shelf.title.isNotBlank(),
                            )
                        }
                    }
                    if (page.continuation.isNotBlank()) {
                        item {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(top = 24.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                VText(
                                    if (loadingMore) tr("loading") else tr("load-more"),
                                    size = 16.sp,
                                    weight = 600,
                                    color = colors.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(24.dp))
                                        .clickable(enabled = !loadingMore) {
                                            loadingMore = true
                                            scope.launch {
                                                val more = runCatching {
                                                    withContext(Dispatchers.IO) {
                                                        Music.catalog("more:${page.continuation}", connections.session)
                                                    }
                                                }.getOrNull()
                                                loadingMore = false
                                                if (more != null) state = LoadState.Ready(page.append(more))
                                            }
                                        }
                                        .padding(horizontal = 18.dp, vertical = 10.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    ui: UiState,
    page: PlaylistPage,
    controller: PlayerController,
    onBack: () -> Unit,
) {
    val colors = vcolors()
    val edge = edge()
    val screen = LocalConfiguration.current.screenWidthDp.dp
    val available = (screen - edge * 2).coerceAtLeast(240.dp)
    val artSize = (available * 0.68f).coerceAtMost(285.dp)
    var query by remember(page) { mutableStateOf(page.query) }
    var loadingMore by remember(page) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val version = controller.libraryVersion
    val visible = remember(page, query, version) {
        page.query = query
        page.visible()
    }
    val playable = page.playable
    val chosen = controller.state.song?.id

    Column(Modifier.fillMaxSize()) {
        NestedBar(page.title, onBack)
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 40.dp + navigationBottom()),
        ) {
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = edge),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(8.dp))
                    if (page.image.isNotBlank()) {
                        Artwork(page.image, Modifier.size(artSize), corner = 12.dp, side = 1080)
                    } else {
                        Box(
                            Modifier
                                .size(artSize)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(Color(0xFF79343C), Color(0xFF1A1012)),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            VIcon("note", 64.dp, Color.White.copy(alpha = 0.8f))
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                    VText(
                        page.title,
                        size = 23.sp,
                        weight = 700,
                        letterSpacing = (-0.75).sp,
                        lineHeight = 27.sp,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(3.dp))
                    VText(
                        page.owner,
                        size = 20.sp,
                        weight = 500,
                        color = colors.accent,
                        letterSpacing = (-0.58).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (page.retry != null || page.remove != null) {
                        Row(
                            Modifier.padding(top = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(20.dp),
                        ) {
                            if (page.retry != null) {
                                VText(
                                    tr("retry"),
                                    size = 15.sp,
                                    weight = 600,
                                    color = colors.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable { page.retry() }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                            if (page.remove != null) {
                                VText(
                                    tr("remove"),
                                    size = 15.sp,
                                    weight = 600,
                                    color = colors.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(18.dp))
                                        .clickable { page.remove() }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                    if (playable.isNotEmpty()) {
                        Spacer(Modifier.height(21.dp))
                        PlayPair(
                            onPlay = { controller.play(playable, 0) },
                            onShuffle = { controller.play(playable, 0, shuffle = true) },
                        )
                        Spacer(Modifier.height(14.dp))
                    }
                    if (page.tracks.size > 4) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(43.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colors.field)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            VIcon("search", 18.dp, colors.secondary)
                            Spacer(Modifier.width(7.dp))
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = colors.fg,
                                    fontSize = 16.sp,
                                    letterSpacing = (-0.3).sp,
                                ),
                                cursorBrush = SolidColor(colors.accent),
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (query.isEmpty()) {
                                            VText(
                                                tr("find-in-playlist"),
                                                size = 16.sp,
                                                color = colors.secondary,
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                }
            }
            if (page.tracks.isEmpty()) {
                item {
                    EmptyState(tr("empty-playlist"), "", modifier = Modifier.padding(horizontal = edge))
                }
            } else {
                items(visible, key = { it }) { index ->
                    val song = page.tracks[index]
                    Box(Modifier.padding(horizontal = edge)) {
                        if (page.missing(index)) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .height(62.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier
                                        .size(47.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(colors.field),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    VIcon("note", 22.dp, colors.secondary)
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    VText(
                                        song.title,
                                        size = 16.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    VText(
                                        song.artist,
                                        size = 14.sp,
                                        color = colors.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                VText(
                                    tr("import-find"),
                                    size = 14.sp,
                                    weight = 600,
                                    color = colors.accent,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .clickable { page.find?.invoke(index) }
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        } else {
                            val position = page.positions.getOrNull(index) ?: 0
                            SongRow(
                                song = song,
                                current = chosen == song.id,
                                playing = controller.state.playing,
                                favorite = song.id in controller.favorites,
                                showSeparator = true,
                                onClick = { controller.play(playable, position.coerceIn(0, playable.lastIndex)) },
                                onMore = {
                                    ui.sheetSong = song
                                    ui.sheet = "options"
                                },
                            )
                        }
                    }
                }
            }
            if (page.loadMore != null) {
                item {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        VText(
                            if (loadingMore) tr("loading") else tr("load-more"),
                            size = 16.sp,
                            weight = 600,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(24.dp))
                                .clickable(enabled = !loadingMore) {
                                    loadingMore = true
                                    page.loadMore { more ->
                                        loadingMore = false
                                        if (more != null) {
                                            // The activity callback replaces the selected page.
                                        }
                                    }
                                }
                                .padding(horizontal = 18.dp, vertical = 10.dp),
                        )
                    }
                }
            }
        }
    }
}
