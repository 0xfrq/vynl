package app.vynl

import android.media.AudioManager
import android.os.Build
import app.vynl.Core.tr
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.takeOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt

private val playerEase = CubicBezierEasing(0.22f, 0.84f, 0.22f, 1f)
private val playerWhite = Color.White
private val playerSecondary = Color(0xCAFFFFFF)

@Composable
fun NowPlaying(
    ui: UiState,
    controller: PlayerController,
    onCollapse: () -> Unit,
) {
    val state = controller.state
    val song = state.song ?: return
    val width = LocalConfiguration.current.screenWidthDp.dp
    val edgeX = (width * 0.08f).coerceAtMost(39.dp)
    val compact = ui.panel != "art"
    val full = ui.fullLyrics && ui.panel == "lyrics"

    // Position is read by the seek row and lyric lines, not by this whole screen.
    LaunchedEffect(ui.panel, ui.fullLyrics, song.id, state.playing, state.loading) {
        while (isActive) {
            controller.tick()
            delay(if (ui.panel == "lyrics") 50L else 180L)
        }
    }

    var lyrics by remember(song.id) { mutableStateOf<LoadState<List<Line>>?>(null) }
    var lyricsReload by remember(song.id) { mutableIntStateOf(0) }
    LaunchedEffect(song.id, ui.panel, lyricsReload) {
        if (ui.panel != "lyrics") return@LaunchedEffect
        if (song.local) {
            lyrics = LoadState.Ready(emptyList())
            return@LaunchedEffect
        }
        lyrics = LoadState.Loading
        val loaded = runCatching {
            withContext(Dispatchers.IO) { Lyrics.load(song, controller.duration) }
        }
        lyrics = loaded.fold(
            onSuccess = { LoadState.Ready(it) },
            onFailure = { LoadState.Failed(it.message.orEmpty()) },
        )
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF3A161D))
            .clickable(enabled = false) {},
    ) {
        AmbientArtwork(song.art, state.playing && !full, Modifier.fillMaxSize())
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    if (ui.panel == "lyrics") {
                        Brush.verticalGradient(
                            0f to Color(0x55110615),
                            0.38f to Color(0x00110615),
                            0.72f to Color(0x40100916),
                            1f to Color(0x6608040A),
                        )
                    } else {
                        Brush.verticalGradient(
                            0f to Color(0x40090510),
                            0.70f to Color(0x7D050309),
                            1f to Color(0x55000000),
                        )
                    },
                ),
        )
        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    top = if (full) statusTop() + 14.dp else statusTop(),
                    bottom = navigationBottom(),
                )
                .padding(horizontal = edgeX),
        ) {
            if (full) {
                FullLyricsHeader(state, controller, ui)
                LyricsBody(
                    state = lyrics,
                    ui = ui,
                    controller = controller,
                    expanded = true,
                    reload = { lyricsReload++ },
                    modifier = Modifier.weight(1f),
                )
            } else {
                PlayerHandle(onCollapse)
                if (compact) {
                    MetaRow(ui, controller, compact = true)
                }
                when (ui.panel) {
                    "art" -> {
                        BoxWithConstraints(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            val side = min(maxWidth.value, maxHeight.value).dp
                            val scale by animateFloatAsState(
                                if (state.playing) 1f else 0.82f,
                                tween(420, easing = CubicBezierEasing(0.22f, 0.86f, 0.22f, 1f)),
                                label = "cover scale",
                            )
                            Box(
                                Modifier
                                    .size(side)
                                    .shadow(
                                        if (state.playing) 18.dp else 10.dp,
                                        RoundedCornerShape(13.dp),
                                        clip = false,
                                        ambientColor = Color.Black.copy(alpha = 0.4f),
                                        spotColor = Color.Black.copy(alpha = 0.35f),
                                    )
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    },
                            ) {
                                Artwork(song.art, Modifier.fillMaxSize(), corner = 13.dp, side = 1080)
                            }
                        }
                        MetaRow(ui, controller, compact = false)
                    }
                    "lyrics" -> {
                        LyricsBody(
                            state = lyrics,
                            ui = ui,
                            controller = controller,
                            expanded = false,
                            reload = { lyricsReload++ },
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PlayerPill(
                                icon = "expand",
                                label = tr("full-screen"),
                                onClick = { ui.fullLyrics = true },
                            )
                        }
                    }
                    "queue" -> QueueBody(
                        ui = ui,
                        controller = controller,
                        modifier = Modifier.weight(1f),
                    )
                }
                PlayerControls(
                    ui = ui,
                    controller = controller,
                    compact = compact,
                    lyricsMode = ui.panel == "lyrics",
                    showVolume = ui.panel != "lyrics",
                )
            }
        }
    }
}

@Composable
private fun PlayerHandle(onCollapse: () -> Unit) {
    val density = LocalDensity.current
    val threshold = with(density) { 80.dp.toPx() }
    Box(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .pointerInput(threshold) {
                var total = 0f
                detectVerticalDragGestures(
                    onDragStart = { total = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        total += dragAmount
                        if (total > 0f) change.consume()
                    },
                    onDragEnd = {
                        if (total > threshold) onCollapse()
                        total = 0f
                    },
                    onDragCancel = { total = 0f },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(37.dp, 5.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0x72FFFFFF)),
        )
    }
}

@Composable
private fun MetaRow(
    ui: UiState,
    controller: PlayerController,
    compact: Boolean,
) {
    val state = controller.state
    val song = state.song ?: return
    val width = LocalConfiguration.current.screenWidthDp.dp
    val compactArt = minOf(width * 0.17f, 74.dp, 70.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 58.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (compact) {
            Box(
                Modifier
                    .size(compactArt)
                    .clickable { ui.panel = "art" },
            ) {
                Artwork(song.art, Modifier.fillMaxSize(), corner = 7.dp, side = 384)
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            VText(
                song.title,
                size = if (compact) 18.sp else 20.sp,
                weight = 650,
                color = playerWhite,
                letterSpacing = (-0.6).sp,
                lineHeight = if (compact) 21.5.sp else 24.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            VText(
                song.artist,
                size = if (compact) 16.sp else 18.sp,
                color = playerSecondary,
                letterSpacing = (-0.4).sp,
                lineHeight = if (compact) 20.sp else 22.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val favorite = song.id in controller.favorites
        PlayerCircle {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(
                        onClickLabel = tr(if (favorite) "unlike" else "like"),
                        onClick = { controller.toggleFavorite(song) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                VIcon(if (favorite) "saved" else "star", 22.dp, playerWhite)
            }
        }
        Spacer(Modifier.width(7.dp))
        PlayerCircle {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(onClickLabel = tr("more")) {
                    ui.sheetSong = song
                    ui.sheet = "options"
                },
                contentAlignment = Alignment.Center,
            ) {
                VIcon("more", 20.dp, playerWhite)
            }
        }
    }
}

@Composable
private fun PlayerCircle(content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0x31FFFFFF), Color(0x17FFFFFF)),
                ),
            )
            .border(0.5.dp, Color(0x40FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun PlayerPill(
    icon: String,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(35.dp)
            .clip(RoundedCornerShape(40.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0x31FFFFFF), Color(0x17FFFFFF)),
                ),
            )
            .border(0.5.dp, Color(0x40FFFFFF), RoundedCornerShape(40.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        VIcon(icon, 15.dp, playerWhite)
        VText(label, size = 13.sp, weight = 620, color = playerWhite, letterSpacing = (-0.1).sp)
    }
}

@Composable
private fun PlayerControls(
    ui: UiState,
    controller: PlayerController,
    compact: Boolean,
    lyricsMode: Boolean,
    showVolume: Boolean,
) {
    Column(Modifier.fillMaxWidth()) {
        SeekBlock(controller)
        TransportBlock(controller)
        if (showVolume) {
            VolumeBlock()
        }
        PlayerTabs(ui)
    }
}

@Composable
private fun SeekBlock(controller: PlayerController) {
    var scrub by remember { mutableStateOf<Float?>(null) }
    val position = controller.position
    val duration = controller.duration
    val max = (duration / 1000f).coerceAtLeast(1f)
    val value = (scrub ?: (position / 1000f)).coerceIn(0f, max)
    Column(Modifier.fillMaxWidth()) {
        VSeekBar(
            value = value,
            max = max,
            enabled = duration > 0,
            activeColor = playerWhite,
            trackColor = Color(0x40FFFFFF),
            onChange = { scrub = it },
            onDone = {
                scrub = null
                controller.seek((it * 1000f).roundToInt())
            },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(top = 0.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VText(clock(value), size = 12.sp, weight = 560, color = Color(0xBBFFFFFF), letterSpacing = 0.sp)
            VText(
                "−" + clock(ceil((max - value).coerceAtLeast(0f))),
                size = 12.sp,
                weight = 560,
                color = Color(0xBBFFFFFF),
                letterSpacing = 0.sp,
            )
        }
    }
}

private fun clock(seconds: Float): String {
    val total = seconds.coerceAtLeast(0f).toInt()
    return "%d:%02d".format(java.util.Locale.ROOT, total / 60, total % 60)
}

@Composable
private fun TransportBlock(controller: PlayerController) {
    val state = controller.state
    Row(
        Modifier
            .fillMaxWidth()
            .height(80.dp)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clickable(onClickLabel = tr("previous")) { controller.step(-1) },
            contentAlignment = Alignment.Center,
        ) {
            VIcon("prev", 46.dp, playerWhite)
        }
        Box(
            Modifier
                .size(82.dp)
                .clickable(onClickLabel = tr(if (state.playing || state.loading) "pause" else "play")) {
                    controller.toggle()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (state.loading) {
                Spinner(34.dp, playerWhite)
            } else {
                VIcon(if (state.playing) "pause" else "play", 52.dp, playerWhite)
            }
        }
        Box(
            Modifier
                .size(72.dp)
                .clickable(onClickLabel = tr("next")) { controller.step(1) },
            contentAlignment = Alignment.Center,
        ) {
            VIcon("next", 46.dp, playerWhite)
        }
    }
}

@Composable
private fun VolumeBlock() {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(AudioManager::class.java) }
    val maxVolume = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    val minVolume = remember {
        if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(AudioManager.STREAM_MUSIC) else 0
    }
    var volume by remember { mutableIntStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC)) }
    var last by remember { mutableIntStateOf(volume.takeIf { it > minVolume } ?: maxVolume / 2) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(500)
            val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            if (current != volume) volume = current
            if (current > minVolume) last = current
        }
    }
    fun apply(value: Int) {
        val next = value.coerceIn(minVolume, maxVolume)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0)
        volume = next
        if (next > minVolume) last = next
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clickable(onClickLabel = tr("mute")) { apply(if (volume > minVolume) minVolume else last) },
            contentAlignment = Alignment.Center,
        ) {
            VIcon(if (volume <= minVolume) "mute" else "volume", 20.dp, Color(0xBCFFFFFF))
        }
        VSeekBar(
            value = (volume - minVolume).toFloat(),
            max = (maxVolume - minVolume).toFloat().coerceAtLeast(1f),
            modifier = Modifier.weight(1f),
            activeColor = playerWhite,
            trackColor = Color(0x40FFFFFF),
            onChange = { apply(it.roundToInt() + minVolume) },
            onDone = { apply(it.roundToInt() + minVolume) },
        )
        Box(
            Modifier
                .size(44.dp)
                .clickable(onClickLabel = tr("volume")) { apply(maxVolume) },
            contentAlignment = Alignment.Center,
        ) {
            VIcon("volume", 20.dp, Color(0xBCFFFFFF))
        }
    }
}

@Composable
private fun PlayerTabs(ui: UiState) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(62.dp)
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        PlayerTab(
            icon = "lyrics",
            label = tr("lyrics"),
            active = ui.panel == "lyrics",
            onClick = { togglePanel(ui, "lyrics") },
        )
        PlayerTab(
            icon = "airplay",
            label = tr("audio-output"),
            active = false,
            onClick = { ui.sheet = "output" },
        )
        PlayerTab(
            icon = "queue",
            label = tr("queue"),
            active = ui.panel == "queue",
            onClick = { togglePanel(ui, "queue") },
        )
    }
}

private fun togglePanel(ui: UiState, panel: String) {
    if (ui.panel == panel) {
        ui.panel = "art"
        ui.fullLyrics = false
    } else {
        ui.panel = panel
        if (panel != "lyrics") ui.fullLyrics = false
    }
}

@Composable
private fun PlayerTab(
    icon: String,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) Color(0xCAFFFFFF) else Color.Transparent)
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        VIcon(icon, if (icon == "airplay") 26.dp else 24.dp, if (active) Color(0xD425212B) else Color(0xE6FFFFFF))
    }
}

@Composable
private fun QueueBody(
    ui: UiState,
    controller: PlayerController,
    modifier: Modifier = Modifier,
) {
    val state = controller.state
    val upcoming = state.queue.drop(state.index + 1)
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QueueMode(icon = "shuffle", active = state.shuffle, modifier = Modifier.weight(1f)) {
                controller.toggleShuffle()
            }
            QueueMode(
                icon = "repeat",
                active = state.repeatMode != 0,
                superscript = if (state.repeatMode == 1) "1" else null,
                modifier = Modifier.weight(1f),
            ) {
                controller.cycleRepeat()
            }
            QueueMode(icon = "infinity", active = false, enabled = false, modifier = Modifier.weight(1f)) {}
            QueueMode(icon = "mix", active = false, enabled = false, modifier = Modifier.weight(1f)) {}
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 42.dp),
        ) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    VText(tr("queue"), size = 17.sp, weight = 620, color = playerWhite, letterSpacing = (-0.28).sp)
                    if (upcoming.isNotEmpty()) {
                        VText(
                            tr("clear"),
                            size = 15.sp,
                            weight = 560,
                            color = Color(0xC9FFFFFF),
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { controller.clearUpcoming() }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            itemsIndexed(upcoming, key = { index, song -> "${state.index + 1 + index}-${song.id}" }) { local, song ->
                val absolute = state.index + 1 + local
                SongRow(
                    song = song,
                    number = absolute + 1,
                    current = false,
                    playing = state.playing,
                    favorite = song.id in controller.favorites,
                    showSeparator = false,
                    showMore = false,
                    onClick = { controller.play(state.queue, absolute) },
                    trailing = {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clickable {
                                    ui.sheetSong = song
                                    ui.queueIndex = absolute
                                    ui.sheet = "queue-options"
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            VIcon("grip", 21.dp, Color(0x9FFFFFFF))
                        }
                    },
                )
            }
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { ui.sheet = "queue-picker" },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        Modifier
                            .size(47.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(Color(0x22FFFFFF)),
                        contentAlignment = Alignment.Center,
                    ) {
                        VIcon("plus", 25.dp, playerWhite)
                    }
                    VText(tr("add-queue"), size = 16.sp, weight = 520, color = playerWhite)
                }
            }
        }
    }
}

@Composable
private fun QueueMode(
    icon: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    superscript: String? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(45.dp))
            .background(if (active) Color(0xCAFFFFFF) else Color(0x2AFFFFFF))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            VIcon(icon, 22.dp, if (active) Color(0xD425212B) else Color(0xE6FFFFFF).copy(alpha = if (enabled) 0.9f else 0.38f))
            if (superscript != null) {
                Text(
                    superscript,
                    color = if (active) Color(0xD425212B) else Color(0xE6FFFFFF),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun FullLyricsHeader(
    state: PlayerUiState,
    controller: PlayerController,
    ui: UiState,
) {
    val song = state.song ?: return
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerCircle {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(onClickLabel = tr("exit-full-screen")) { ui.fullLyrics = false },
                contentAlignment = Alignment.Center,
            ) {
                VIcon("contract", 19.dp, playerWhite)
            }
        }
        Column(
            Modifier.weight(1f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VText(
                song.title,
                size = 15.sp,
                weight = 600,
                color = playerWhite,
                letterSpacing = (-0.3).sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            VText(
                song.artist,
                size = 13.sp,
                color = Color(0xCFFFFFFF),
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PlayerCircle {
            Box(
                Modifier
                    .size(44.dp)
                    .clickable(onClickLabel = tr(if (state.playing) "pause" else "play")) { controller.toggle() },
                contentAlignment = Alignment.Center,
            ) {
                if (state.loading) {
                    Spinner(21.dp, playerWhite)
                } else {
                    VIcon(if (state.playing) "pause" else "play", 20.dp, playerWhite)
                }
            }
        }
    }
}

@Composable
private fun LyricsBody(
    state: LoadState<List<Line>>?,
    ui: UiState,
    controller: PlayerController,
    expanded: Boolean,
    reload: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        null, is LoadState.Loading -> Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Spinner(24.dp, Color(0xCCFFFFFF))
        }
        is LoadState.Failed -> Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            EmptyState(
                title = tr("offline"),
                body = "",
                actionLabel = tr("retry"),
                onAction = reload,
            )
        }
        is LoadState.Ready -> {
            val lines = state.value
            if (lines.isEmpty()) {
                Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    VText(
                        tr("lyrics-empty"),
                        size = 16.sp,
                        color = Color(0xCCFFFFFF),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            } else {
                LyricsList(
                    lines = lines,
                    controller = controller,
                    expanded = expanded,
                    modifier = modifier,
                )
            }
        }
    }
}

@Composable
private fun LyricsList(
    lines: List<Line>,
    controller: PlayerController,
    expanded: Boolean,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val timed = lines.any { it.ms >= 0 }
    val active by remember(lines) {
        derivedStateOf {
            if (!timed) -1
            else {
                val at = controller.position + 55
                lines.indexOfLast { it.ms >= 0 && it.ms <= at }
            }
        }
    }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    var browsing by remember { mutableStateOf(false) }
    val reduced = rememberReducedMotion()
    val density = LocalDensity.current

    LaunchedEffect(dragged) {
        if (dragged) {
            browsing = true
        } else if (browsing) {
            delay(3500)
            browsing = false
        }
    }
    LaunchedEffect(active, browsing, expanded) {
        if (active < 0 || browsing) return@LaunchedEffect
        val viewport = listState.layoutInfo.viewportSize.height
        val inset = min(viewport * 0.24f, with(density) { 126.dp.toPx() })
        if (reduced) {
            listState.scrollToItem(active, scrollOffset = -inset.roundToInt())
        } else {
            listState.animateScrollToItem(active, scrollOffset = -inset.roundToInt())
        }
    }

    val topFade = if (expanded) 0.08f else 0.13f
    val bottomFade = if (expanded) 0.86f else 0.78f
    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Transparent,
                        topFade to Color.Black,
                        bottomFade to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            },
        contentPadding = PaddingValues(
            top = if (expanded) 18.dp else 24.dp,
            bottom = if (expanded) 160.dp else 110.dp,
        ),
    ) {
        itemsIndexed(lines, key = { index, line -> "$index-${line.ms}" }) { index, line ->
            LyricLine(
                line = line,
                index = index,
                lines = lines,
                active = index == active,
                browsing = browsing,
                distant = active >= 0 && kotlin.math.abs(active - index) > 1,
                expanded = expanded,
                playing = controller.state.playing,
                reduced = reduced,
                controller = controller,
            )
        }
    }
}

@Composable
private fun LyricLine(
    line: Line,
    index: Int,
    lines: List<Line>,
    active: Boolean,
    browsing: Boolean,
    distant: Boolean,
    expanded: Boolean,
    playing: Boolean,
    reduced: Boolean,
    controller: PlayerController,
) {
    val width = LocalConfiguration.current.screenWidthDp.dp
    val fontSize = if (expanded) {
        (width.value * 0.081f).coerceIn(28f, 37f)
    } else {
        (width.value * 0.077f).coerceIn(26f, 35f)
    }.sp
    val scale by animateFloatAsState(
        if (active) 1f else 0.965f,
        tween(560, easing = CubicBezierEasing(0.22f, 0.8f, 0.22f, 1f)),
        label = "lyric scale",
    )
    val baseColor = when {
        browsing -> Color(0xDCFFFFFF)
        active -> Color.White
        else -> Color(0x70FFFFFF)
    }
    val animatedColor = androidx.compose.animation.animateColorAsState(
        baseColor,
        tween(400),
        label = "lyric color",
    ).value

    val text: Any = if (active && playing && !reduced && line.ms >= 0) {
        val end = lines.getOrNull(index + 1)?.ms?.takeIf { it > line.ms } ?: controller.duration.takeIf { it > line.ms } ?: (line.ms + 4000)
        karaoke(line.text, line.ms, end, controller.position)
    } else {
        line.text
    }

    val clickable = if (line.ms >= 0) {
        Modifier.clickable {
            controller.seek(line.ms)
            if (!controller.state.playing && !controller.state.loading) controller.toggle()
        }
    } else {
        Modifier
    }

    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
            }
            .then(if (distant && !browsing) Modifier.blur(0.75.dp) else Modifier)
            .then(clickable)
            .padding(vertical = if (expanded) 14.dp else 11.dp),
    ) {
        if (text is AnnotatedString) {
            Text(
                text = text,
                color = animatedColor,
                fontSize = fontSize,
                fontWeight = FontWeight(710),
                letterSpacing = (-0.95).sp,
                lineHeight = fontSize * 1.18f,
            )
        } else {
            Text(
                text = text as String,
                color = animatedColor,
                fontSize = fontSize,
                fontWeight = FontWeight(710),
                letterSpacing = (-0.95).sp,
                lineHeight = fontSize * 1.18f,
            )
        }
    }
}

private fun karaoke(text: String, start: Int, end: Int, now: Int): AnnotatedString {
    val words = text.split(' ')
    val total = text.length.coerceAtLeast(1)
    val span = ((end - start).coerceAtLeast(1)) * 0.88f
    var offset = 0
    return buildAnnotatedString {
        for ((index, word) in words.withIndex()) {
            val wordStart = start + span * offset / total
            val wordSpan = span * word.length.coerceAtLeast(1) / total
            val progress = ((now - wordStart) / wordSpan.coerceAtLeast(1f)).coerceIn(0f, 1f)
            val alpha = 0.64f + 0.36f * progress
            withStyle(SpanStyle(color = Color.White.copy(alpha = alpha))) {
                append(word)
            }
            if (index < words.lastIndex) append(' ')
            offset += word.length + 1
        }
    }
}
