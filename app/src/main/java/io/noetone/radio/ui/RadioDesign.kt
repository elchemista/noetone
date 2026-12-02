package io.noetone.radio.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.noetone.radio.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal val Ink = Color(0xFF131410)
internal val Panel = Color(0xFF1E211A)
internal val PanelHigh = Color(0xFF272B22)
internal val Line = Color(0xFF3B4134)
internal val Paper = Color(0xFFF0EDE1)
internal val Muted = Color(0xFFB7B8A7)
internal val Gold = Color(0xFFF2C578)
internal val OnGold = Color(0xFF2E210C)

private val radioScheme = darkColorScheme(
    primary = Gold,
    onPrimary = OnGold,
    primaryContainer = Color(0xFF403322),
    onPrimaryContainer = Color(0xFFFFDEA5),
    background = Ink,
    onBackground = Paper,
    surface = Panel,
    onSurface = Paper,
    surfaceVariant = PanelHigh,
    onSurfaceVariant = Muted,
    outline = Color(0xFF7E8172),
    outlineVariant = Line,
    secondary = Color(0xFFC1CEAA),
    error = Color(0xFFFFB4A7),
)

private val baseTypography = Typography()
internal val radioTypography = Typography(
    displaySmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 42.sp,
        lineHeight = 46.sp,
        letterSpacing = (-1.6).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 34.sp,
        lineHeight = 39.sp,
        letterSpacing = (-0.9).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = 28.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.4).sp,
    ),
    titleMedium = baseTypography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = baseTypography.labelSmall.copy(letterSpacing = 1.45.sp),
)

@Composable
internal fun RadioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = radioScheme, typography = radioTypography, content = content)
}

@Composable
internal fun SignalIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(24.dp)) {
        val levels = floatArrayOf(.25f, .52f, .88f, .60f, .30f)
        levels.forEachIndexed { index, level ->
            val x = size.width * (.14f + index * .18f)
            val height = size.height * level * .5f
            drawLine(
                color,
                Offset(x, center.y - height),
                Offset(x, center.y + height),
                strokeWidth = size.width * .075f,
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
internal fun PlayControl(playing: Boolean, label: String, onClick: () -> Unit, size: Dp = 54.dp) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(size),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = Gold, contentColor = OnGold),
    ) {
        if (playing) {
            Canvas(Modifier.size(24.dp).semantics { contentDescription = label }) {
                val bar = this.size.width * .2f
                val top = this.size.height * .17f
                val height = this.size.height - 2 * top
                drawRect(OnGold, Offset(this.size.width * .21f, top), Size(bar, height))
                drawRect(OnGold, Offset(this.size.width * .59f, top), Size(bar, height))
            }
        } else {
            Icon(Icons.Default.PlayArrow, contentDescription = label, modifier = Modifier.size(29.dp))
        }
    }
}

@Composable
internal fun StationDial(
    playing: Boolean,
    canPlay: Boolean,
    canResume: Boolean,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val deckCenter = center
            val radius = size.minDimension * .47f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFF504028), Color(0xFF2E3121), Color(0x0023271A)),
                    center = deckCenter,
                    radius = radius * 1.08f,
                ),
                radius = radius * 1.08f,
            )
            repeat(8) { index ->
                drawCircle(
                    color = Gold.copy(alpha = if (index % 3 == 0) .24f else .10f),
                    center = deckCenter,
                    radius = radius * (.39f + index * .077f),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            repeat(72) { tick ->
                val angle = tick * PI / 36 - PI / 2
                val direction = Offset(cos(angle).toFloat(), sin(angle).toFloat())
                val major = tick % 6 == 0
                drawLine(
                    color = Gold.copy(alpha = if (major) .74f else .25f),
                    start = deckCenter + direction * radius * if (major) .88f else .93f,
                    end = deckCenter + direction * radius,
                    strokeWidth = if (major) 1.5.dp.toPx() else 1.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color(0xFF3E3928), Color(0xFF20231B)),
                    center = deckCenter,
                    radius = radius * .62f,
                ),
                center = deckCenter,
                radius = radius * .35f,
            )
            drawCircle(Line, radius * .35f, deckCenter, style = Stroke(1.dp.toPx()))
            if (playing) {
                drawCircle(Gold, 3.dp.toPx(), deckCenter - Offset(0f, radius))
            }
        }
        if (canPlay) {
            val label = when {
                playing -> R.string.ui_action_pause_radio
                canResume -> R.string.ui_action_resume
                else -> R.string.ui_action_play_radio
            }
            PlayControl(playing, stringResource(label), onPlay, 72.dp)
        } else {
            Box(
                Modifier.size(62.dp).background(Color(0xFF342F21), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                SignalIcon(Gold, Modifier.size(33.dp))
            }
        }
    }
}

private val covers = listOf(
    listOf(Color(0xFF4A5134), Color(0xFF202A20)),
    listOf(Color(0xFF674D34), Color(0xFF32261A)),
    listOf(Color(0xFF354D4B), Color(0xFF202928)),
    listOf(Color(0xFF644C4B), Color(0xFF2C242A)),
)

@Composable
internal fun EpisodeCover(id: String, modifier: Modifier = Modifier) {
    val colors = covers[Math.floorMod(id.hashCode(), covers.size)]
    Canvas(
        modifier.clip(RoundedCornerShape(12.dp)).background(Brush.linearGradient(colors)),
    ) {
        val radius = size.minDimension
        val origin = Offset(size.width * .28f, size.height * .78f)
        for (index in 1..7) {
            drawCircle(
                color = Paper.copy(alpha = if (index == 4) .49f else .22f),
                radius = radius * .15f * index,
                center = origin,
                style = Stroke(1.dp.toPx()),
            )
        }
        drawCircle(Gold.copy(alpha = .8f), radius * .055f, origin)
    }
}
