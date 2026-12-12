package com.bitsaje.app.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.bitsaje.app.R
import com.bitsaje.app.ui.theme.AlabasterBright
import com.bitsaje.app.ui.theme.ObsidianMarble
import com.bitsaje.app.ui.theme.ObsidianVoid
import com.bitsaje.app.ui.theme.PlatinumSilver
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ObsidianMarbleBackdrop(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(modifier = modifier) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(ObsidianVoid, ObsidianMarble, ObsidianVoid)
                )
            )

            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.14f),
                    radius = size.width * 0.85f
                ),
                radius = size.width * 0.85f,
                center = Offset(size.width * 0.5f, size.height * 0.14f)
            )

            val vein1 = Path().apply {
                moveTo(0f, size.height * 0.16f)
                cubicTo(
                    size.width * 0.34f, size.height * 0.08f,
                    size.width * 0.68f, size.height * 0.25f,
                    size.width, size.height * 0.12f
                )
            }
            drawPath(
                path = vein1,
                color = Color.White.copy(alpha = 0.07f),
                style = Stroke(width = 1.8f)
            )

            val vein2 = Path().apply {
                moveTo(0f, size.height * 0.62f)
                cubicTo(
                    size.width * 0.28f, size.height * 0.69f,
                    size.width * 0.72f, size.height * 0.48f,
                    size.width, size.height * 0.65f
                )
            }
            drawPath(
                path = vein2,
                color = PlatinumSilver.copy(alpha = 0.05f),
                style = Stroke(width = 1.4f)
            )
        }
        content()
    }
}

@Composable
fun GreyhoundRunnerAnimation(
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "greyhound_sprint")

    val gallopPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 390 else 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gallop_phase"
    )

    val sweepProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 1650 else 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "sweep_progress"
    )

    val trackRush by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 460 else 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "track_rush"
    )

    val leapY = if (isRunning) (-4f - sin(gallopPhase) * 9f) else sin(gallopPhase) * 1.2f
    val pitchDeg = if (isRunning) (-cos(gallopPhase) * 3.2f) else 0f
    val stretchX = if (isRunning) (1f + sin(gallopPhase) * 0.055f) else 1f
    val stretchY = if (isRunning) (1f - sin(gallopPhase) * 0.045f) else 1f

    val sweepAlpha = if (!isRunning) {
        1f
    } else when {
        sweepProgress < 0.14f -> sweepProgress / 0.14f
        sweepProgress > 0.84f -> ((1f - sweepProgress) / 0.16f).coerceIn(0f, 1f)
        else -> 1f
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(104.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            // Halo claroscuro suave bajo el galgo
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = if (isRunning) 0.19f else 0.08f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.5f, h * 0.55f),
                    radius = w * 0.44f
                ),
                radius = w * 0.44f,
                center = Offset(w * 0.5f, h * 0.55f)
            )

            // Horizonte abierto sin recuadro
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.34f), Color.Transparent)
                ),
                start = Offset(0f, h * 0.88f),
                end = Offset(w, h * 0.88f),
                strokeWidth = 1.6f
            )

            if (isRunning) {
                // Marcas de suelo corriendo hacia atrás en paralelo
                for (i in 0..8) {
                    val x = w - ((trackRush + i * 0.125f) % 1f) * (w + 60f)
                    drawLine(
                        color = AlabasterBright.copy(alpha = 0.42f),
                        start = Offset(x, h * 0.93f),
                        end = Offset(x - 28f, h * 0.93f),
                        strokeWidth = 2f,
                        cap = StrokeCap.Round
                    )
                }

                // Ráfagas de aire a alta velocidad
                for (i in 0..4) {
                    val xStart = w - ((trackRush + i * 0.21f) % 1f) * w
                    val y = h * (0.20f + (i % 3) * 0.22f)
                    drawLine(
                        color = AlabasterBright.copy(alpha = if (i % 2 == 0) 0.7f else 0.35f),
                        start = Offset(xStart, y),
                        end = Offset((xStart - 64f).coerceAtLeast(0f), y),
                        strokeWidth = 2.2f,
                        cap = StrokeCap.Round
                    )
                }
            }
        }

        // Estela fantasma trasera cuando el galgo galopa
        if (isRunning) {
            Image(
                painter = painterResource(id = R.drawable.greyhound_cyborg),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth(0.76f)
                    .height(82.dp)
                    .graphicsLayer {
                        val travelX = (-0.26f + sweepProgress * 0.52f) * size.width
                        translationX = travelX - 24f
                        translationY = leapY
                        rotationZ = pitchDeg
                        scaleX = stretchX
                        scaleY = stretchY
                        alpha = sweepAlpha * 0.26f
                    }
            )
        }

        // PNG transparente original del galgo cyborg galopando
        Image(
            painter = painterResource(id = R.drawable.greyhound_cyborg),
            contentDescription = "Galgo Cyborg Bitsaje Greyhound Boost",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .height(82.dp)
                .graphicsLayer {
                    translationX = if (isRunning) (-0.26f + sweepProgress * 0.52f) * size.width else 0f
                    translationY = leapY
                    rotationZ = pitchDeg
                    scaleX = stretchX
                    scaleY = stretchY
                    alpha = sweepAlpha
                }
        )
    }
}

@Composable
fun GreyhoundCornerBadge(
    isRunning: Boolean,
    modifier: Modifier = Modifier
) {
    val transition = rememberInfiniteTransition(label = "greyhound_corner")

    val gallopPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 410 else 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "corner_gallop_phase"
    )

    val sweepProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = if (isRunning) 1550 else 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "corner_sweep_progress"
    )

    val leapY = if (isRunning) (-2f - sin(gallopPhase) * 4.5f) else sin(gallopPhase) * 0.8f
    val pitchDeg = if (isRunning) (-cos(gallopPhase) * 2.8f) else 0f
    val stretchX = if (isRunning) (1f + sin(gallopPhase) * 0.05f) else 1f
    val stretchY = if (isRunning) (1f - sin(gallopPhase) * 0.04f) else 1f

    val sweepAlpha = if (!isRunning) {
        0.95f
    } else when {
        sweepProgress < 0.14f -> sweepProgress / 0.14f
        sweepProgress > 0.84f -> ((1f - sweepProgress) / 0.16f).coerceIn(0f, 1f)
        else -> 1f
    }

    Box(
        modifier = modifier
            .width(120.dp)
            .height(42.dp)
            .clipToBounds(),
        contentAlignment = Alignment.CenterEnd
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.28f), Color.Transparent)
                ),
                start = Offset(0f, h * 0.88f),
                end = Offset(w, h * 0.88f),
                strokeWidth = 1.2f
            )
        }

        Image(
            painter = painterResource(id = R.drawable.greyhound_cyborg),
            contentDescription = "Greyhound Boost",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .width(92.dp)
                .height(36.dp)
                .graphicsLayer {
                    translationX = if (isRunning) (-0.28f + sweepProgress * 0.44f) * size.width else 0f
                    translationY = leapY
                    rotationZ = pitchDeg
                    scaleX = stretchX
                    scaleY = stretchY
                    alpha = sweepAlpha
                }
        )
    }
}
