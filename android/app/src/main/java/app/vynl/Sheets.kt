package app.vynl

import app.vynl.Core.tr
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
fun SheetHost(
    activity: MainActivity,
    ui: UiState,
    controller: PlayerController,
    connections: Connections,
    imports: Imports,
    library: Library,
) {
    val which = ui.sheet ?: return
    val colors = vcolors()
    val edge = edge()
    val screenHeight = LocalConfiguration.current.screenHeightDp.dp
    var shown by remember(which) { mutableStateOf(false) }
    LaunchedEffect(which) { shown = true }
    val slide by animateFloatAsState(
        if (shown) 0f else 1f,
        tween(260, easing = CubicBezierEasing(0.22f, 0.83f, 0.31f, 1f)),
        label = "sheet",
    )
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.50f))
                .clickable { ui.closeSheet() },
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = screenHeight * 0.91f)
                .graphicsLayer { translationY = slide * size.height * 0.75f }
                .shadow(24.dp, RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp), clip = false)
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp))
                .background(colors.layer)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = edge)
                .padding(bottom = navigationBottom() + 12.dp),
        ) {
            when (which) {
                "profile" -> {
                    SheetHeader(tr("account"), ui)
                    ProfileBody(activity, ui, controller, connections, library)
                }
                "options" -> {
                    val song = ui.sheetSong
                    if (song != null) {
                        SheetHeader(song.title, ui)
                        SongOptionsBody(activity, ui, controller, song)
                    } else {
                        ui.closeSheet()
                    }
                }
                "queue-options" -> {
                    val song = ui.sheetSong
                    if (song != null) {
                        SheetHeader(song.title, ui)
                        QueueOptionsBody(ui, controller, song)
                    } else {
                        ui.closeSheet()
                    }
                }
                "queue-picker" -> {
                    SheetHeader(tr("add-queue"), ui)
                    QueuePickerBody(ui, controller, library)
                }
                "timer" -> {
                    SheetHeader(tr("timer"), ui)
                    TimerBody(ui, controller)
                }
                "output" -> {
                    SheetHeader(tr("audio-output"), ui)
                    OutputBody(ui, activity)
                }
                "add" -> {
                    SheetHeader(tr("add-to-library"), ui)
                    AddBody(activity, ui, connections, imports)
                }
                else -> {
                    LaunchedEffect(which) { ui.closeSheet() }
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(title: String, ui: UiState) {
    val colors = vcolors()
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 12.dp, bottom = 12.dp)
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        VText(
            title,
            size = 21.sp,
            weight = 710,
            letterSpacing = (-0.78).sp,
            lineHeight = 25.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        FieldCircleButton(
            icon = "close",
            label = tr("close"),
            size = 36.dp,
            iconSize = 17.dp,
            onClick = { ui.closeSheet() },
        )
    }
}

@Composable
private fun SheetSection(title: String) {
    val colors = vcolors()
    Spacer(Modifier.height(18.dp))
    VText(
        title,
        size = 15.sp,
        weight = 530,
        color = colors.secondary,
        letterSpacing = (-0.3).sp,
    )
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun SheetOption(
    icon: String?,
    label: String,
    accent: Boolean = true,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = vcolors()
    Column(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (icon != null) {
                VIcon(
                    icon,
                    22.dp,
                    when {
                        danger -> colors.accent
                        accent -> colors.accent
                        else -> colors.fg
                    }.copy(alpha = if (enabled) 1f else 0.38f),
                )
            }
            VText(
                label,
                size = 17.sp,
                weight = 400,
                letterSpacing = (-0.38).sp,
                color = if (danger) colors.accent else colors.fg.copy(alpha = if (enabled) 1f else 0.38f),
                modifier = Modifier.weight(1f),
            )
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.sep))
    }
}

@Composable
private fun ProfileBody(
    activity: MainActivity,
    ui: UiState,
    controller: PlayerController,
    connections: Connections,
    library: Library,
) {
    val colors = vcolors()
    val version = ui.accountVersion
    val name = remember(version) { connections.name }
    val avatar = remember(version) { connections.avatar }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AvatarView(connections, ui, size = 43.dp)
        Column(Modifier.weight(1f)) {
            VText(
                name.ifBlank { tr("my-profile") },
                size = 19.sp,
                weight = 590,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (connections.session != null) {
                VText(
                    tr("account"),
                    size = 13.sp,
                    color = colors.secondary,
                )
            }
        }
    }
    SheetOption(icon = "user", label = tr("sync")) {
        ui.closeSheet()
        connections.show()
    }
    if (connections.session == null) {
        SheetOption(icon = "user", label = tr("login-google")) {
            ui.closeSheet()
            connections.connect()
        }
    }
    SheetSection(tr("appearance"))
    val dark = ui.theme != "light"
    SheetOption(
        icon = if (dark) "check" else "new",
        label = tr("dark"),
        accent = dark,
        onClick = {
            activity.setThemeChoice("dark")
            ui.theme = "dark"
        },
    )
    SheetOption(
        icon = if (!dark) "check" else "new",
        label = tr("light"),
        accent = !dark,
        onClick = {
            activity.setThemeChoice("light")
            ui.theme = "light"
        },
    )
    SheetSection(tr("playback"))
    SheetOption(icon = "queue", label = tr("listening-history")) {
        ui.closeSheet()
        ui.openTab("library")
        ui.libraryView = "history"
    }
    SheetOption(icon = "timer", label = tr("timer")) {
        ui.sheet = "timer"
    }
    DataSaverRow(library, controller)
    Spacer(Modifier.height(14.dp))
    VText(
        tr("vynl-note"),
        size = 14.sp,
        color = colors.secondary,
        lineHeight = 19.6.sp,
    )
}

@Composable
private fun DataSaverRow(library: Library, controller: PlayerController) {
    val colors = vcolors()
    var saver by remember { mutableStateOf(library.saver) }
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            VText(tr("saver"), size = 17.sp, letterSpacing = (-0.38).sp)
            VText(
                tr("saver-detail"),
                size = 13.sp,
                color = colors.secondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = saver,
            onCheckedChange = {
                saver = it
                library.saver = it
                controller.service?.queueChanged()
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = colors.accent,
                checkedBorderColor = colors.accent,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = colors.field,
                uncheckedBorderColor = colors.sep,
            ),
        )
    }
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.sep))
}

@Composable
private fun SongOptionsBody(
    activity: MainActivity,
    ui: UiState,
    controller: PlayerController,
    song: Song,
) {
    val favorite = song.id in controller.favorites
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(song.cover, Modifier.size(62.dp), corner = 9.dp, side = 384)
        Column(Modifier.weight(1f)) {
            VText(song.title, size = 19.sp, weight = 590, maxLines = 2, overflow = TextOverflow.Ellipsis)
            VText(
                song.artist,
                size = 14.sp,
                color = vcolors().secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    SheetOption(
        icon = if (favorite) "saved" else "star",
        label = tr(if (favorite) "undo-favorite" else "favorite"),
    ) {
        controller.toggleFavorite(song)
        ui.closeSheet()
    }
    SheetOption(icon = "addNext", label = tr("play-next")) {
        controller.append(song, next = true)
        ui.closeSheet()
        ui.showNotice(tr("queued"))
    }
    SheetOption(icon = "addLast", label = tr("add-queue")) {
        controller.append(song, next = false)
        ui.closeSheet()
        ui.showNotice(tr("queued"))
    }
    if (!song.local && song.artist.isNotBlank()) {
        SheetOption(icon = "artist", label = tr("artists")) {
            ui.openArtist(song.artist)
        }
    }
    if (!song.local) {
        SheetOption(icon = "lyrics", label = tr("view-lyrics")) {
            if (controller.state.song?.id != song.id) controller.play(listOf(song), 0)
            ui.openPlayer("lyrics")
        }
    }
    if (!song.local) {
        SheetOption(icon = "infinity", label = tr("radio")) {
            ui.closeSheet()
            activity.startRadio(song)
        }
    }
    SheetOption(icon = "share", label = tr("share")) {
        ui.closeSheet()
        activity.shareSong(song)
    }
    SheetOption(icon = "timer", label = tr("timer")) {
        ui.sheet = "timer"
    }
}

@Composable
private fun QueueOptionsBody(ui: UiState, controller: PlayerController, song: Song) {
    val index = ui.queueIndex
    val state = controller.state
    val current = state.index
    if (index > current + 1) {
        SheetOption(icon = "up", label = tr("move-up")) {
            controller.editUpcoming(index, index - 1)
            ui.closeSheet()
        }
    }
    if (index in (current + 1) until state.queue.lastIndex) {
        SheetOption(icon = "down", label = tr("move-down")) {
            controller.editUpcoming(index, index + 1)
            ui.closeSheet()
        }
    }
    SheetOption(icon = "trash", label = tr("remove"), danger = true) {
        controller.editUpcoming(index, null)
        ui.closeSheet()
    }
    SheetOption(icon = "more", label = tr("more")) {
        ui.sheet = "options"
    }
}

@Composable
private fun QueuePickerBody(ui: UiState, controller: PlayerController, library: Library) {
    val colors = vcolors()
    val songs = remember(ui.libraryVersion, controller.libraryVersion) {
        (library.songs("favorites") + library.songs("history")).distinctBy { it.id }
    }
    if (songs.isEmpty()) {
        EmptyState(tr("no-music"), tr("no-music-body"))
    } else {
        for (song in songs) {
            Column(Modifier.fillMaxWidth().clickable {
                controller.append(song, next = false)
                ui.showNotice(tr("queued"))
            }) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Artwork(song.cover, Modifier.size(43.dp), corner = 6.dp, side = 160)
                    Column(Modifier.weight(1f)) {
                        VText(song.title, size = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        VText(
                            song.artist,
                            size = 14.sp,
                            color = colors.secondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    VIcon("plus", 22.dp, colors.accent)
                }
            }
        }
    }
}

@Composable
private fun TimerBody(ui: UiState, controller: PlayerController) {
    val timerActive = controller.state.timerActive
    for (minutes in listOf(15, 30, 45, 60)) {
        SheetOption(
            icon = "timer",
            label = "$minutes ${tr("minutes")}",
            accent = false,
            onClick = {
                controller.sleep(minutes)
                ui.closeSheet()
                ui.showNotice(tr("timer-set"))
            },
        )
    }
    SheetOption(
        icon = "close",
        label = tr("timer-off"),
        accent = timerActive,
        onClick = {
            controller.sleep(0)
            ui.closeSheet()
            ui.showNotice(tr("timer-canceled"))
        },
    )
}

@Composable
private fun OutputBody(ui: UiState, activity: MainActivity) {
    val colors = vcolors()
    val context = LocalContext.current
    val outputs = remember(context) { AudioOutputs(context) }
    var tick by remember { mutableIntStateOf(0) }
    val routes = remember(tick) { outputs.list() }
    LaunchedEffect(Unit) {
        activity.ensureBluetoothPermission()
        while (isActive) {
            delay(1000)
            tick++
        }
    }
    val selectedId = routes.firstOrNull { it.selected }?.id ?: routes.firstOrNull { it.speaker }?.id
    if (routes.isEmpty()) {
        VText(
            tr("output-note"),
            size = 14.sp,
            color = colors.secondary,
            lineHeight = 19.6.sp,
        )
    } else {
        for (route in routes) {
            val label = when {
                route.speaker -> tr("this-device")
                route.name.isNotBlank() -> route.name
                route.bluetooth -> tr("bluetooth-device")
                else -> tr("audio-output")
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClickLabel = label) {
                        if (!outputs.select(route.id)) {
                            ui.showNotice(tr("output-switch-failed"))
                        } else {
                            tick++
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                VIcon(if (route.bluetooth) "airplay" else "volume", 22.dp, colors.fg)
                VText(
                    label,
                    size = 17.sp,
                    weight = 500,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (route.id == selectedId) VIcon("check", 20.dp, colors.accent)
            }
        }
    }
    if (routes.none { it.bluetooth }) {
        Spacer(Modifier.height(8.dp))
        VText(
            tr("bluetooth-off"),
            size = 14.sp,
            color = colors.secondary,
            lineHeight = 19.6.sp,
        )
    }
    Spacer(Modifier.height(10.dp))
    VText(
        tr("output-note"),
        size = 14.sp,
        color = colors.secondary,
        lineHeight = 19.6.sp,
    )
}

@Composable
private fun AddBody(
    activity: MainActivity,
    ui: UiState,
    connections: Connections,
    imports: Imports,
) {
    SheetOption(icon = "playlist", label = tr("open-playlists")) {
        ui.closeSheet()
        connections.library()
    }
    SheetOption(icon = "download", label = tr("import-spotify")) {
        ui.closeSheet()
        imports.prompt()
    }
    SheetOption(icon = "songs", label = tr("local")) {
        ui.closeSheet()
        activity.openFiles()
    }
    SheetOption(icon = "user", label = tr("sync")) {
        ui.closeSheet()
        connections.show()
    }
}
