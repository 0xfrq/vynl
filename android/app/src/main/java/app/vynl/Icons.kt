package app.vynl

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

private data class IconSpec(
    val path: String,
    val filled: Boolean = false,
    val stroke: Float = 2.12f,
    val rotation: Float = 0f,
)

private val icons = mapOf(
    "home" to IconSpec("M2 10.2 10.2 3a2.8 2.8 0 0 1 3.6 0L22 10.2v10.1q0 1.7-1.8 1.7H15v-7h-6v7H3.8Q2 22 2 20.3z", filled = true),
    "new" to IconSpec("M4 2H9Q11 2 11 4V9Q11 11 9 11H4Q2 11 2 9V4Q2 2 4 2ZM15 2H20Q22 2 22 4V9Q22 11 20 11H15Q13 11 13 9V4Q13 2 15 2ZM4 13H9Q11 13 11 15V20Q11 22 9 22H4Q2 22 2 20V15Q2 13 4 13ZM15 13H20Q22 13 22 15V20Q22 22 20 22H15Q13 22 13 20V15Q13 13 15 13Z", filled = true),
    "library" to IconSpec("M6.3 2q0-1.7 2-1.7h7.4q2 0 2 1.7zM4 5q0-1.9 2-1.9h12q2 0 2 1.9zM3 8.7q0-2.4 2.6-2.4h12.8Q21 6.3 21 8.7v12Q21 23 18.4 23H5.6Q3 23 3 20.7zM10 11v6.4c-4.5.3-3.9 4 .1 2.9q1.1-.4 1.1-1.8v-5.1l4.3-1v3.8c-4.2.2-4.1 4.5-.1 3q1.3-.5 1.3-1.9V9.4z", filled = true),
    "play" to IconSpec("M5 4.4Q5 1.5 7.6 3l13 7.6q2.3 1.4 0 2.8L7.6 21Q5 22.5 5 19.6z", filled = true),
    "pause" to IconSpec("M4.6 3.5Q4.6 2 6.1 2h2.8q1.5 0 1.5 1.5v17Q10.4 22 9 22H6.1q-1.5 0-1.5-1.5zm9 0Q13.6 2 15.1 2h2.8q1.5 0 1.5 1.5v17q0 1.5-1.5 1.5h-2.8q-1.5 0-1.5-1.5z", filled = true),
    "next" to IconSpec("M1 6q0-2 1.8-.9l8.3 5V6q0-2 1.7-.9l9.5 5.8q1.7 1.1 0 2.2l-9.5 5.8q-1.7 1.1-1.7-.9v-4.1l-8.3 5Q1 20 1 18z", filled = true),
    "prev" to IconSpec("M1 6q0-2 1.8-.9l8.3 5V6q0-2 1.7-.9l9.5 5.8q1.7 1.1 0 2.2l-9.5 5.8q-1.7 1.1-1.7-.9v-4.1l-8.3 5Q1 20 1 18z", filled = true, rotation = 180f),
    "user" to IconSpec("M12 12a4.8 5.4 0 1 0-.01 0M2 22c0-11.6 20-11.6 20 0z", filled = true),
    "note" to IconSpec("M10 5q0-1 .9-1.2l9-2Q21 1.5 21 3v13c0 4.1-6.7 5-6.7 1.6 0-2.8 5.1-2.3 5.1-3.5v-7l-7.8 1.7V18c0 4.2-6.8 5.2-6.8 1.7 0-2.8 5.2-2.3 5.2-3.4z", filled = true),
    "expand" to IconSpec("M3 9V3h6M15 3h6v6M3 15v6h6M15 21h6v-6"),
    "contract" to IconSpec("M9 3v6H3M21 9h-6V3M9 21v-6H3M21 15h-6v6"),
    "search" to IconSpec("M17.5 10a7.5 7.5 0 1 1-15 0 7.5 7.5 0 1 1 15 0ZM16 16l6 6"),
    "more" to IconSpec("M5 12h.1M12 12h.1M19 12h.1", stroke = 4f),
    "chevron" to IconSpec("m9 5 7 7-7 7", stroke = 3f),
    "back" to IconSpec("m15.5 4-8 8 8 8"),
    "plus" to IconSpec("M12 4v16M4 12h16"),
    "minus" to IconSpec("M4 12h16"),
    "close" to IconSpec("m5 5 14 14M5 19 19 5"),
    "check" to IconSpec("m4 12 5 5L20 5"),
    "star" to IconSpec("m12 2 2.8 7 7.4.3-5.8 4.8 2 7.2-6.4-4.1-6.4 4.1 2-7.2-5.8-4.8L9.2 9Z"),
    "saved" to IconSpec("m12 2 2.8 7 7.4.3-5.8 4.8 2 7.2-6.4-4.1-6.4 4.1 2-7.2-5.8-4.8L9.2 9Z", filled = true),
    "queue" to IconSpec("M8.5 5H22M8.5 12H22M8.5 19H22M2.4 5h.5M2.4 12h.5M2.4 19h.5"),
    "lyrics" to IconSpec("M5 3h14q3 0 3 3v9q0 3-3 3h-8l-5 4v-4H5q-3 0-3-3V6q0-3 3-3Zm4 6v1q0 2-1 2.5M9 9H8v1h1m6-1v1q0 2-1 2.5M15 9h-1v1h1"),
    "airplay" to IconSpec("M12 16 6 22h12zM4.7 17.8a10 10 0 1 1 14.6 0M7 15.3a6.6 6.6 0 1 1 10 0m-7.6-2.2a2.99 2.99 0 1 1 5.2 0"),
    "shuffle" to IconSpec("M2 6h2q3.5 0 8 6t8 6h2l-3-3m0 6 3-3M2 18h2q2.5 0 5-3m6-6q2.6-3 5-3h2l-3-3m0 6 3-3"),
    "repeat" to IconSpec("M4 14V9q0-4 4-4h11m-3-3 3 3-3 3m4 2v5q0 4-4 4H5l3-3m0 6-3-3"),
    "infinity" to IconSpec("M12 12C-2-8-2 32 12 12S26 32 12 12"),
    "mix" to IconSpec("M14 8A6.5 6.5 0 1 0 14 16M23 12a6.5 6.5 0 1 1-13 0 6.5 6.5 0 1 1 13 0m-6.5-.1v.2"),
    "mute" to IconSpec("M2 10h3l5-4v12l-5-4H2Z", stroke = 1.4f),
    "volume" to IconSpec("M2 10h3l5-4v12l-5-4H2ZM14 9a5 5 0 0 1 0 6m3-9a9 9 0 0 1 0 12m3-15a14 14 0 0 1 0 18", stroke = 1.4f),
    "wave" to IconSpec("M2 12h2.5l1.5-5 3 11 3-14 3 10 2-2H22", stroke = 1.5f),
    "playlist" to IconSpec("M2 5h10M2 10h10M2 15h7m8-10v13c0 4-7 4-7 1q0-2 7-3M17 5l5-1v4l-5 1"),
    "albums" to IconSpec("M7 3h10M5 6h14M5 9h14q2 0 2 2v9q0 2-2 2H5q-2 0-2-2v-9q0-2 2-2z"),
    "artist" to IconSpec("M10 4a4 4 0 1 1 0 8 4 4 0 1 1 0-8ZM2 21c0-10 16-10 16 0H2ZM17 4q5 3 0 7m1 3q4 2 4 6"),
    "songs" to IconSpec("M10 5 21 3v13c0 4-6 4-6 1q0-2 6-3m-11-9v13c0 4-6 4-6 1q0-2 6-3M10 9l11-2"),
    "download" to IconSpec("M12 2v13l5-5m-5 5-5-5m-4 5v4q0 2 2 2h14q2 0 2-2v-4"),
    "share" to IconSpec("M8 10H4v12h16V10h-4M12 15V2L8 6m4-4 4 4"),
    "trash" to IconSpec("M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7"),
    "sort" to IconSpec("M7 21V3L3 7m4-4 4 4m6-4v18l4-4m-4 4-4-4"),
    "grip" to IconSpec("M2 7h20M2 12h20M2 17h20"),
    "timer" to IconSpec("M21 13a9 9 0 1 1-18 0 9 9 0 1 1 18 0M12 9v4l3 2M10 1h4"),
    "pencil" to IconSpec("m3 17 14-14q1-1 2 0l2 2q1 1 0 2L7 21l-5 1zM15 5l4 4"),
    "up" to IconSpec("M12 21V3l-7 7m7-7 7 7"),
    "down" to IconSpec("M12 3v18l-7-7m7 7 7-7"),
    "addNext" to IconSpec("M2 5h19M2 12h10M5 19h19M16 9l5 3-5 3Z"),
    "addLast" to IconSpec("M2 5h19M2 12h19M5 19h10M16 16l5 3-5 3Z"),
)

@Composable
fun VIcon(
    name: String,
    size: Dp,
    tint: Color = vcolors().fg,
    modifier: Modifier = Modifier,
) {
    val spec = remember(name) { icons[name] ?: icons.getValue("note") }
    val path = remember(spec.path) {
        PathParser().parsePathString(spec.path).toPath().apply { fillType = PathFillType.EvenOdd }
    }
    Canvas(modifier.size(size)) {
        rotate(spec.rotation, pivot = Offset(this.size.width / 2f, this.size.height / 2f)) {
            val scale = this.size.width / 24f
            withTransform({ scale(scale, scale, pivot = Offset.Zero) }) {
                if (spec.filled) {
                    drawPath(path, tint)
                } else {
                    drawPath(
                        path,
                        tint,
                        style = Stroke(spec.stroke, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }
    }
}
