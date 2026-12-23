package app.vynl

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.Settings
import app.vynl.Core.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

@Composable
fun statusTop(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()

@Composable
fun navigationBottom(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding().coerceAtLeast(12.dp)

private val GENERATED_MIXES = intArrayOf(
    R.drawable.vynl_mix_0, R.drawable.vynl_mix_1, R.drawable.vynl_mix_2,
    R.drawable.vynl_mix_3, R.drawable.vynl_mix_4, R.drawable.vynl_mix_5,
    R.drawable.vynl_mix_6, R.drawable.vynl_mix_7, R.drawable.vynl_mix_8,
)

@Composable
fun rememberCover(source: String, side: Int): State<Bitmap?> {
    val context = LocalContext.current
    return produceState<Bitmap?>(initialValue = null, source, side) {
        if (source.isBlank()) {
            value = null
            return@produceState
        }
        if (source.startsWith("vynl:mix:")) {
            val index = source.removePrefix("vynl:mix:").toIntOrNull()
            value = index?.let(GENERATED_MIXES::getOrNull)
                ?.let { BitmapFactory.decodeResource(context.resources, it) }
            return@produceState
        }
        value = null
        Covers.artwork(context, source, side) { value = it }
    }
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

@Composable
fun Artwork(
    source: String,
    modifier: Modifier = Modifier,
    corner: Dp = 6.dp,
    circle: Boolean = false,
    side: Int = 384,
) {
    val colors = vcolors()
    val shape = if (circle) CircleShape else RoundedCornerShape(corner)
    val bitmap by rememberCover(source, side)
    Box(
        modifier
            .clip(shape)
            .background(colors.field),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        } else {
            VIcon("note", 38.dp, colors.fg.copy(alpha = 0.22f))
        }
    }
}

private fun ambientPalette(bitmap: Bitmap): List<Color> {
    val sample = Bitmap.createScaledBitmap(bitmap, 5, 5, true)
    return listOf(0 to 0, 4 to 1, 1 to 4, 4 to 4).map { (x, y) ->
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(sample.getPixel(x, y), hsv)
        hsv[1] = (hsv[1] * 1.3f).coerceIn(0.18f, 0.9f)
        hsv[2] = (hsv[2] * 1.05f).coerceIn(0.36f, 0.82f)
        Color(android.graphics.Color.HSVToColor(hsv))
    }
}

@Composable
fun AmbientArtwork(source: String, playing: Boolean, modifier: Modifier = Modifier) {
    val bitmap by rememberCover(source, 384)
    val reduced = rememberReducedMotion()
    val palette = remember(bitmap) {
        bitmap?.let(::ambientPalette) ?: listOf(Color(0xFF5A263D), Color(0xFF573C61), Color(0xFF292338), Color(0xFF363B4A))
    }
    var phase by remember { mutableFloatStateOf(0.35f) }
    LaunchedEffect(playing, reduced) {
        if (!playing || reduced) return@LaunchedEffect
        var previous = withFrameNanos { it }
        while (true) {
            val frame = withFrameNanos { it }
            phase = (phase + (frame - previous).coerceAtMost(100_000_000L) / 21_000_000_000f) % 1f
            previous = frame
        }
    }
    Crossfade(palette, modifier = modifier, animationSpec = tween(650), label = "ambient palette") { colors ->
        Canvas(Modifier.fillMaxSize()) {
            val t = (kotlin.math.sin(phase * 2f * kotlin.math.PI).toFloat() + 1f) / 2f
            drawRect(colors[3])
            val radius = size.maxDimension * 0.62f
            val centers = listOf(
                Offset(size.width * (0.12f + 0.63f * t), size.height * 0.14f),
                Offset(size.width * (0.94f - 0.6f * t), size.height * (0.4f + 0.25f * t)),
                Offset(size.width * (0.2f + 0.25f * t), size.height * (0.96f - 0.28f * t)),
            )
            centers.forEachIndexed { index, center ->
                drawRect(Brush.radialGradient(listOf(colors[index], colors[index].copy(alpha = 0f)), center, radius))
            }
        }
    }
}

@Composable
fun AvatarView(
    connections: Connections,
    ui: UiState,
    size: Dp = 44.dp,
    onClick: (() -> Unit)? = null,
    contentLabel: String? = null,
) {
    val colors = vcolors()
    val version = ui.accountVersion
    val name = remember(version) { connections.name }
    val avatar = remember(version) { connections.avatar }
    val bitmap by rememberCover(avatar, 160)
    val base = Modifier
        .size(size)
        .clip(CircleShape)
        .background(
            Brush.verticalGradient(listOf(Color(0xFFB4BCC9), Color(0xFF7A8495))),
        )
    val label = contentLabel?.let {
        Modifier.semantics { contentDescription = it }
    } ?: Modifier
    Box(
        modifier = (if (onClick != null) base.clickable(onClick = onClick) else base).then(label),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null && avatar.isNotBlank()) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
            )
        } else {
            VIcon("user", (size.value * 0.7f).dp, Color.White)
        }
        if (name.isBlank() && image == null) {
            // The gradient silhouette matches the reference when no account is connected.
        }
    }
}

@Composable
fun TopHeader(
    title: String,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .padding(bottom = 21.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        VText(
            title,
            size = h1Size(),
            weight = 735,
            letterSpacing = (-1.35).sp,
            lineHeight = h1Size() * 1.15f,
            maxLines = 1,
        )
        trailing()
    }
}

@Composable
fun SectionTitle(
    title: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
    plain: Boolean = false,
) {
    val colors = vcolors()
    val clickable = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier
    Row(
        modifier = modifier
            .then(clickable)
            .heightIn(min = if (plain) 0.dp else 44.dp)
            .padding(
                top = if (plain) 5.dp else 0.dp,
                bottom = if (plain) 13.dp else 0.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VText(
            title,
            size = h2Size(),
            weight = 710,
            letterSpacing = (-0.78).sp,
            lineHeight = h2Size() * 1.18f,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (showChevron) {
            Spacer(Modifier.width(3.dp))
            Box(Modifier.padding(top = 2.dp)) {
                VIcon("chevron", 20.dp, colors.secondary.copy(alpha = 0.78f))
            }
        }
    }
}

@Composable
fun FeatureCard(
    card: Card,
    kicker: String,
    modifier: Modifier = Modifier,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    val colors = vcolors()
    Box(
        modifier
            .aspectRatio(0.75f)
            .clip(RoundedCornerShape(15.dp))
            .clickable(onClick = onOpen),
    ) {
        Artwork(
            source = card.image,
            modifier = Modifier.fillMaxSize(),
            corner = 15.dp,
            side = 640,
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color(0x22000000),
                        0.24f to Color.Transparent,
                        0.53f to Color.Transparent,
                        1f to Color(0xCC000000),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VIcon("note", 12.dp, Color.White)
            Spacer(Modifier.width(2.dp))
            Text(
                "Vynl",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight(650),
                letterSpacing = (-0.35).sp,
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 58.dp, bottom = 16.dp),
        ) {
            Text(
                kicker,
                color = Color.White.copy(alpha = 0.94f),
                fontSize = 13.sp,
                fontWeight = FontWeight(440),
                letterSpacing = (-0.2).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(1.dp))
            Text(
                card.title,
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight(650),
                letterSpacing = (-0.55).sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (card.byline.isNotBlank()) {
                Spacer(Modifier.height(1.dp))
                Text(
                    card.byline,
                    color = Color.White.copy(alpha = 0.94f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight(440),
                    letterSpacing = (-0.28).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 11.dp)
                .size(44.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.25f))
                .border(0.5.dp, Color.White.copy(alpha = 0.28f), CircleShape)
                .clickable(onClick = onPlay),
            contentAlignment = Alignment.Center,
        ) {
            VIcon("play", 18.dp, Color.White)
        }
    }
}

@Composable
fun SquareTile(
    card: Card,
    modifier: Modifier = Modifier,
    round: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = vcolors()
    Column(modifier.clickable(onClick = onClick)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(if (round || card.artist) CircleShape else RoundedCornerShape(9.dp))
                .border(
                    0.5.dp,
                    Color(0x40808080),
                    if (round || card.artist) CircleShape else RoundedCornerShape(9.dp),
                ),
        ) {
            Artwork(
                card.image,
                Modifier.fillMaxSize(),
                corner = 9.dp,
                circle = round || card.artist,
            )
        }
        Spacer(Modifier.height(6.dp))
        VText(
            card.title,
            size = 15.sp,
            letterSpacing = (-0.25).sp,
            lineHeight = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val subtitle = if (card.playlist) tr("playlist") else card.byline
        if (subtitle.isNotBlank()) {
            VText(
                subtitle,
                size = 14.sp,
                color = colors.secondary,
                letterSpacing = (-0.25).sp,
                lineHeight = 17.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PlayingBars(color: Color, modifier: Modifier = Modifier) {
    val bars = 4
    val transition = rememberInfiniteTransition(label = "levels")
    val heights = List(bars) { index ->
        val v by transition.animateFloat(
            initialValue = 0.18f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(600, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
                initialStartOffset = StartOffset(index * -170),
            ),
            label = "bar $index",
        )
        v
    }
    Canvas(modifier.size(18.dp, 20.dp)) {
        val barWidth = 3.dp.toPx()
        val gap = 2.dp.toPx()
        val maxHeight = size.height
        for (i in 0 until bars) {
            val height = maxHeight * heights[i]
            drawRoundRect(
                color,
                topLeft = Offset(i * (barWidth + gap), size.height - height),
                size = Size(barWidth, height),
                cornerRadius = CornerRadius(barWidth / 2, barWidth / 2),
            )
        }
    }
}

@Composable
fun MoreButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    Box(
        modifier
            .size(44.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        VIcon("more", 21.dp, colors.secondary)
    }
}

@Composable
fun SongRow(
    song: Song,
    modifier: Modifier = Modifier,
    number: Int? = null,
    current: Boolean = false,
    playing: Boolean = false,
    favorite: Boolean = false,
    duration: String? = null,
    showSeparator: Boolean = false,
    showMore: Boolean = true,
    onClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val colors = vcolors()
    val active = current && playing
    Column(modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = if (number != null) 50.dp else 62.dp)
                .clickable(onClick = onClick ?: {}),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (number != null) {
                Box(Modifier.width(40.dp), contentAlignment = Alignment.CenterStart) {
                    if (active) {
                        PlayingBars(colors.accent, Modifier.size(18.dp, 18.dp))
                    } else {
                        VText(
                            number.toString(),
                            size = 14.sp,
                            color = colors.secondary,
                            letterSpacing = 0.sp,
                        )
                    }
                }
            } else {
                Box(Modifier.size(47.dp), contentAlignment = Alignment.Center) {
                    if (active) {
                        Box(
                            Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.46f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlayingBars(Color.White)
                        }
                    } else {
                        Artwork(song.cover, Modifier.fillMaxSize(), corner = 6.dp, side = 160)
                    }
                }
                Spacer(Modifier.width(12.dp))
            }
            Column(Modifier.weight(1f)) {
                VText(
                    song.title,
                    size = 16.5.sp,
                    weight = 400,
                    lineHeight = 21.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (song.artist.isNotBlank()) {
                    VText(
                        song.artist,
                        size = 14.sp,
                        color = colors.secondary,
                        lineHeight = 18.2.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (favorite) {
                Box(Modifier.padding(horizontal = 5.dp)) {
                    VIcon("saved", 13.dp, colors.accent)
                }
            }
            if (duration != null) {
                VText(
                    duration,
                    size = 14.sp,
                    color = colors.secondary,
                    letterSpacing = 0.sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            if (trailing != null) {
                trailing()
            } else if (showMore) {
                MoreButton(onClick = onMore ?: {})
            }
        }
        if (showSeparator) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = if (number != null) 40.dp else 59.dp)
                    .height(0.5.dp)
                    .background(colors.sep),
            )
        }
    }
}

@Composable
fun PlayPair(
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            Modifier
                .weight(1f)
                .height(46.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.field)
                .clickable(onClick = onPlay),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VIcon("play", 17.dp, colors.accent)
            Spacer(Modifier.width(7.dp))
            VText(tr("play"), size = 17.sp, weight = 620, color = colors.accent, letterSpacing = (-0.4).sp)
        }
        Row(
            Modifier
                .weight(1f)
                .height(46.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(colors.field)
                .clickable(onClick = onShuffle),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VIcon("shuffle", 19.dp, colors.accent)
            Spacer(Modifier.width(7.dp))
            VText(tr("shuffle"), size = 17.sp, weight = 620, color = colors.accent, letterSpacing = (-0.4).sp)
        }
    }
}

@Composable
fun ActionRow(
    label: String,
    icon: String,
    accent: Boolean = true,
    trailingChevron: Boolean = true,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    val colors = vcolors()
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VIcon(icon, 25.dp, if (accent) colors.accent else colors.fg)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                VText(
                    label,
                    size = 21.sp,
                    letterSpacing = (-0.6).sp,
                    lineHeight = 25.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    VText(
                        subtitle,
                        size = 13.sp,
                        color = colors.secondary,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (trailingChevron) {
                VIcon("chevron", 16.dp, colors.secondary)
            }
        }
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.sep))
    }
}

@Composable
fun IconButton(
    icon: String,
    label: String,
    size: Dp = 44.dp,
    iconSize: Dp = 23.dp,
    color: Color = vcolors().fg,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        VIcon(icon, iconSize, color)
    }
}

@Composable
fun FieldCircleButton(
    icon: String,
    label: String,
    size: Dp = 44.dp,
    iconSize: Dp = 23.dp,
    color: Color = vcolors().fg,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    Box(
        modifier
            .size(size)
            .clip(CircleShape)
            .background(colors.field)
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        VIcon(icon, iconSize, color)
    }
}

@Composable
fun GlassCircleButton(
    icon: String,
    label: String,
    size: Dp = 44.dp,
    iconSize: Dp = 23.dp,
    color: Color = vcolors().fg,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    Box(
        modifier
            .size(size)
            .glass(colors, CircleShape)
            .clickable(onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        VIcon(icon, iconSize, color)
    }
}

@Composable
fun Spinner(size: Dp, color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "spin")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(650, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "spin angle",
    )
    Canvas(modifier.size(size).graphicsLayer { rotationZ = angle }) {
        drawArc(
            color,
            startAngle = -90f,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
fun VSeekBar(
    value: Float,
    max: Float,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    activeColor: Color = Color.White,
    trackColor: Color = Color.White.copy(alpha = 0.25f),
    onChange: (Float) -> Unit = {},
    onDone: (Float) -> Unit,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf<Float?>(null) }
    val animatedTrack by animateDpAsState(if (dragging) 12.dp else 6.dp, tween(140), label = "track")
    val fraction = if (max > 0f) ((dragValue ?: value) / max).coerceIn(0f, 1f) else 0f
    val currentChange by rememberUpdatedState(onChange)
    val currentDone by rememberUpdatedState(onDone)
    Box(
        modifier
            .fillMaxWidth()
            .height(37.dp)
            .pointerInput(enabled, max) {
                if (!enabled || max <= 0f) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val width = size.width.toFloat().coerceAtLeast(1f)
                    fun at(x: Float) = (x / width).coerceIn(0f, 1f) * max
                    var current = at(down.position.x)
                    dragging = true
                    dragValue = current
                    currentChange(current)
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            dragValue = null
                            dragging = false
                            currentDone(current)
                            break
                        }
                        current = at(change.position.x)
                        dragValue = current
                        currentChange(current)
                        change.consume()
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val height = animatedTrack.toPx()
            val top = (size.height - height) / 2f
            drawRoundRect(
                trackColor,
                topLeft = Offset(0f, top),
                size = Size(size.width, height),
                cornerRadius = CornerRadius(height / 2f, height / 2f),
            )
            drawRoundRect(
                activeColor,
                topLeft = Offset(0f, top),
                size = Size(size.width * fraction, height),
                cornerRadius = CornerRadius(height / 2f, height / 2f),
            )
        }
    }
}

@Composable
fun MiniPlayer(
    ui: UiState,
    controller: PlayerController,
    onOpenDrag: (Float) -> Unit,
    onOpenDragEnd: (Boolean) -> Unit,
) {
    val colors = vcolors()
    val state = controller.state
    val song = state.song ?: return
    val density = LocalDensity.current
    val threshold = with(density) { 38.dp.toPx() }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .glass(colors, 100.dp)
            .pointerInput(song.id, threshold) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var delta = Offset.Zero
                    var vertical = false
                    var horizontal = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        delta += change.position - change.previousPosition
                        if (!vertical && !horizontal && delta.getDistance() > viewConfiguration.touchSlop) {
                            vertical = delta.y < 0f && kotlin.math.abs(delta.y) > kotlin.math.abs(delta.x)
                            horizontal = kotlin.math.abs(delta.x) > kotlin.math.abs(delta.y)
                        }
                        if (vertical) {
                            change.consume()
                            onOpenDrag((-delta.y).coerceAtLeast(0f))
                        } else if (horizontal) change.consume()
                    }
                    if (vertical) onOpenDragEnd(delta.y < -threshold)
                    else if (horizontal && kotlin.math.abs(delta.x) > threshold) {
                        controller.step(if (delta.x < 0) 1 else -1)
                    }
                }
            }
            .padding(start = 16.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .height(52.dp)
                .clickable(onClickLabel = tr("now"), onClick = { ui.openPlayer() })
                .semantics { contentDescription = tr("now") },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Artwork(song.cover, Modifier.size(33.dp), corner = 6.dp, side = 160)
            Spacer(Modifier.width(10.dp))
            VText(
                song.title,
                size = 15.sp,
                weight = 530,
                lineHeight = 18.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            Modifier
                .size(44.dp)
                .clickable(
                    onClickLabel = tr(if (state.playing || state.loading) "pause" else "play"),
                    onClick = { controller.toggle() },
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (state.loading) {
                Spinner(21.dp, colors.fg)
            } else {
                VIcon(if (state.playing) "pause" else "play", 23.dp, colors.fg)
            }
        }
        Box(
            Modifier
                .size(44.dp)
                .clickable(onClickLabel = tr("next"), onClick = { controller.step(1) }),
            contentAlignment = Alignment.Center,
        ) {
            VIcon("next", 29.dp, colors.fg)
        }
    }
}

@Composable
fun TabDock(ui: UiState) {
    val colors = vcolors()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .height(62.dp)
                .glass(colors, 100.dp)
                .padding(4.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val tabs = listOf("home" to "home", "new" to "new", "library" to "library")
            val selection = tabs.indexOfFirst { it.first == ui.tab }
            val tabWidth = maxWidth / tabs.size
            val indicator by animateDpAsState(
                tabWidth * selection.coerceAtLeast(0),
                androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 330f),
                label = "tab selection",
            )
            val indicatorAlpha by animateFloatAsState(if (selection >= 0) 1f else 0f, tween(190), label = "tab visibility")
            Box(
                Modifier
                    .offset(x = indicator)
                    .width(tabWidth)
                    .fillMaxHeight()
                    .alpha(indicatorAlpha)
                    .clip(RoundedCornerShape(60.dp))
                    .background(colors.active),
            )
            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            for ((key, label) in tabs) {
                val active = ui.tab == key
                val tint by animateColorAsState(if (active) colors.accent else colors.fg, tween(200), label = "tab tint")
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(60.dp))
                        .clickable(onClickLabel = tr(label)) {
                            if (!active) ui.openTab(key)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        VIcon(
                            if (key == "library") "library" else key,
                            24.dp,
                            tint,
                        )
                        Spacer(Modifier.height(3.dp))
                        VText(
                            tr(label),
                            size = 10.5.sp,
                            weight = 570,
                            color = tint,
                            letterSpacing = (-0.18).sp,
                            lineHeight = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        }
        Box(
            Modifier
                .size(62.dp)
                .glass(colors, CircleShape)
                .clickable(onClickLabel = tr("search")) {
                    if (ui.tab != "search") ui.openTab("search")
                },
            contentAlignment = Alignment.Center,
        ) {
            VIcon("search", 27.dp, if (ui.tab == "search") colors.accent else colors.fg)
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    body: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = vcolors()
    Column(
        modifier
            .fillMaxWidth()
            .padding(top = 64.dp, bottom = 40.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VText(title, size = 23.sp, weight = 700, letterSpacing = (-0.7).sp)
        Spacer(Modifier.height(7.dp))
        VText(
            body,
            size = 16.sp,
            color = colors.secondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            maxLines = 3,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(14.dp))
            VText(
                actionLabel,
                size = 16.sp,
                weight = 600,
                color = colors.accent,
                modifier = Modifier.clickable(onClick = onAction),
            )
        }
    }
}

@Composable
fun NoticeHost(ui: UiState, modifier: Modifier = Modifier) {
    val colors = vcolors()
    LaunchedEffect(ui.noticeVersion) {
        if (ui.notice != null) {
            delay(2100)
            ui.notice = null
        }
    }
    AnimatedVisibility(
        visible = ui.notice != null,
        modifier = modifier,
        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 2 },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { it / 2 },
    ) {
        Box(
            Modifier
                .padding(horizontal = 16.dp)
                .widthIn(max = 320.dp)
                .clip(RoundedCornerShape(23.dp))
                .background(colors.field)
                .padding(horizontal = 21.dp, vertical = 13.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.Center,
        ) {
            VText(
                ui.notice.orEmpty(),
                size = 15.sp,
                weight = 580,
                lineHeight = 18.sp,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}

@Composable
fun CoverBackground(source: String, modifier: Modifier = Modifier) {
    val colors = vcolors()
    Box(modifier.background(colors.bg))
}
