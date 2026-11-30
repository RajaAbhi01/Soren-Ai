package com.example.ui.components

import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import android.graphics.PathMeasure
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import kotlinx.coroutines.delay

/**
 * Reusable official Soren Ai brushstroke-circle star emblem (vector, adapts to Light/Dark tint).
 */
@Composable
fun SorenEmblemIcon(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    contentDescription: String? = "Soren AI emblem"
) {
    Icon(
        painter = painterResource(id = R.drawable.ic_soren_emblem),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size)
    )
}

/**
 * Reusable official Soren Ai serif wordmark vector (aspect ratio 556:124).
 */
@Composable
fun SorenWordmarkLogo(
    modifier: Modifier = Modifier,
    height: Dp = 26.dp,
    tint: Color = MaterialTheme.colorScheme.onBackground,
    contentDescription: String? = "Soren AI"
) {
    Icon(
        painter = painterResource(id = R.drawable.ic_soren_wordmark),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier
            .height(height)
            .aspectRatio(556f / 124f)
    )
}

/**
 * Compact avatar badge for Soren AI assistant responses and headers.
 * Uses official warm ivory / obsidian contrast matching the Soren Ai brand kit.
 */
@Composable
fun SorenAvatarBadge(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp
) {
    val isDark = isSystemInDarkTheme()
    val containerColor = if (isDark) Color(0xFF1A2321) else Color(0xFFF7F5EC)
    val inkColor = if (isDark) Color(0xFFF5F4EE) else Color(0xFF141414)
    val borderColor = if (isDark) Color(0xFF2E3D3A) else Color(0xFFDFDCCA)
    val corner = (size.value * 0.30f).dp

    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(corner))
            .background(containerColor)
            .border(1.dp, borderColor, RoundedCornerShape(corner)),
        contentAlignment = Alignment.Center
    ) {
        SorenEmblemIcon(
            size = (size.value * 0.72f).dp,
            tint = inkColor,
            contentDescription = "Soren AI avatar"
        )
    }
}

private data class BrandPathSpec(
    val pathData: String,
    val scale: Float,
    val translateX: Float,
    val translateY: Float,
    val delaySec: Float,
    val durationSec: Float,
    val strokeWidth: Float,
    val isEmblem: Boolean,
    val evenOdd: Boolean = false
)

private data class CompiledBrandPath(
    val fullPath: androidx.compose.ui.graphics.Path,
    val contours: List<Pair<AndroidPath, Float>>,
    val delaySec: Float,
    val durationSec: Float,
    val strokeWidth: Float,
    val isEmblem: Boolean
)

/**
 * Full-screen native 60fps Jetpack Compose rendition of the official Soren Ai
 * animated draw-on SVG logo played once when the app opens.
 *
 * Automatically adapts to Android's system Light & Dark/Night mode with zero manual toggle.
 * Tapping anywhere skips the splash cleanly.
 */
@Composable
fun SorenAnimatedSplashOverlay(
    visible: Boolean,
    onFinished: () -> Unit
) {
    val isDark = isSystemInDarkTheme()
    val splashBg = if (isDark) Color(0xFF0E1413) else Color(0xFFF7F5EC)
    val emblemInk = if (isDark) Color(0xFFF5F4EE) else Color(0xFF0E0E0E)
    val wordmarkInk = if (isDark) Color(0xFFECEBE4) else Color(0xFF262626)
    val captionInk = if (isDark) Color(0xFF93A8A2) else Color(0xFF626661)

    val elapsedSec = remember { Animatable(0f) }
    var dismissed by remember { mutableStateOf(false) }

    val compiledPaths = remember { compileOfficialSorenBrandPaths() }
    val reusableAndroidSegment = remember { AndroidPath() }

    LaunchedEffect(visible) {
        if (!visible || dismissed) return@LaunchedEffect
        elapsedSec.animateTo(
            targetValue = 2.35f,
            animationSpec = tween(durationMillis = 2350, easing = LinearEasing)
        )
        delay(160L)
        if (!dismissed) {
            dismissed = true
            onFinished()
        }
    }

    AnimatedVisibility(
        visible = visible && !dismissed,
        exit = fadeOut(animationSpec = tween(durationMillis = 320))
    ) {
        val tSec = elapsedSec.value
        val footerAlpha = ((tSec - 1.40f) / 0.45f).coerceIn(0f, 1f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(splashBg)
                .statusBarsPadding()
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    if (!dismissed) {
                        dismissed = true
                        onFinished()
                    }
                }
                .testTag("soren_animated_splash"),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth(0.76f)
                        .aspectRatio(VIEWPORT_W / VIEWPORT_H)
                ) {
                    val scaleX = size.width / VIEWPORT_W
                    val scaleY = size.height / VIEWPORT_H
                    val uniformScale = minOf(scaleX, scaleY)
                    val offsetX = (size.width - VIEWPORT_W * uniformScale) / 2f
                    val offsetY = (size.height - VIEWPORT_H * uniformScale) / 2f

                    withTransform({
                        translate(left = offsetX, top = offsetY)
                        scale(scaleX = uniformScale, scaleY = uniformScale, pivot = androidx.compose.ui.geometry.Offset.Zero)
                        translate(left = -VIEWPORT_X, top = -VIEWPORT_Y)
                    }) {
                        for (item in compiledPaths) {
                            val rawLocal = ((tSec - item.delaySec) / item.durationSec).coerceIn(0f, 1f)
                            if (rawLocal <= 0f) continue
                            val eased = easeInOutCubic(rawLocal)
                            val baseColor = if (item.isEmblem) emblemInk else wordmarkInk

                            // 1. Calligraphic fill fade-in (45% -> 100%, matching @keyframes lm-fill)
                            if (eased > 0.45f) {
                                val fillAlpha = ((eased - 0.45f) / 0.55f).coerceIn(0f, 1f)
                                drawPath(
                                    path = item.fullPath,
                                    color = baseColor.copy(alpha = fillAlpha)
                                )
                            }

                            // 2. Stroke trace draw-on (0% -> 55% draw, 55% -> 100% fade out, matching @keyframes lm-trace)
                            val traceProgress = (eased / 0.55f).coerceIn(0f, 1f)
                            val strokeAlpha = when {
                                eased < 0.03f -> (eased / 0.03f).coerceIn(0f, 1f)
                                eased <= 0.55f -> 1f
                                else -> (1f - (eased - 0.55f) / 0.45f).coerceIn(0f, 1f)
                            }
                            if (strokeAlpha > 0.01f && traceProgress > 0f) {
                                reusableAndroidSegment.reset()
                                for ((contourPath, length) in item.contours) {
                                    val measure = PathMeasure(contourPath, false)
                                    measure.getSegment(
                                        0f,
                                        length * traceProgress,
                                        reusableAndroidSegment,
                                        true
                                    )
                                }
                                drawPath(
                                    path = reusableAndroidSegment.asComposePath(),
                                    color = baseColor.copy(alpha = strokeAlpha),
                                    style = Stroke(
                                        width = item.strokeWidth,
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                Text(
                    text = "${stringResource(R.string.brand_credit)}  •  © 2026 Soren Ai",
                    style = MaterialTheme.typography.labelMedium,
                    color = captionInk,
                    modifier = Modifier.alpha(footerAlpha)
                )
            }
        }
    }
}

private fun easeInOutCubic(t: Float): Float {
    return if (t < 0.5f) {
        4f * t * t * t
    } else {
        1f - ((-2f * t + 2f).let { it * it * it } / 2f)
    }
}

private const val VIEWPORT_X = 128.34f
private const val VIEWPORT_Y = 121.75f
private const val VIEWPORT_W = 545.49f
private const val VIEWPORT_H = 527.94f

private fun compileOfficialSorenBrandPaths(): List<CompiledBrandPath> {
    return OFFICIAL_BRAND_SPECS.map { spec ->
        val parsed = PathParser().parsePathString(spec.pathData).toPath()
        val androidPath = AndroidPath(parsed.asAndroidPath())
        val matrix = Matrix().apply {
            setScale(spec.scale, spec.scale)
            postTranslate(spec.translateX, spec.translateY)
        }
        androidPath.transform(matrix)

        val composeFull = androidPath.asComposePath().apply {
            if (spec.evenOdd) fillType = PathFillType.EvenOdd
        }

        // Pre-split all contours of compound SVG paths so every sub-contour traces simultaneously
        val contours = mutableListOf<Pair<AndroidPath, Float>>()
        val pm = PathMeasure(androidPath, false)
        do {
            val len = pm.length
            if (len > 0.5f) {
                val single = AndroidPath()
                pm.getSegment(0f, len, single, true)
                contours.add(single to len)
            }
        } while (pm.nextContour())

        CompiledBrandPath(
            fullPath = composeFull,
            contours = contours,
            delaySec = spec.delaySec,
            durationSec = spec.durationSec,
            strokeWidth = spec.strokeWidth,
            isEmblem = spec.isEmblem
        )
    }
}

/**
 * Exact vector path definitions & staggered choreography from `soren-ai-animated-logo-draw.svg`.
 */
private val OFFICIAL_BRAND_SPECS: List<BrandPathSpec> = listOf(
    // Official Brushstroke-Circle Star Emblem
    BrandPathSpec(
        pathData = "M254.643 53.727c3.564 .325 4.07 .656 3.622 2.368-.286 1.095-.126 1.918 .357 1.829 2.2-.403 3.269 .197 2.752 1.544-.31 .808-.859 1.412-1.219 1.342-.36-.07-1.555 .28-2.655 .778-1.699 .769-1.398 .998 2 1.517 3.424 .523 3.064 .632-2.5 .754-47.883 1.051-91.199 17.006-126.539 46.608-23.646 19.807-44.035 48.401-55.997 78.533-6.242 15.723-12.115 38.54-12.582 48.881-.114 2.526-.143 2.512-.793-.381l-.674-3-.696 3.321c-.578 2.752-1.042 3.211-2.708 2.682-2.319-.735-2.754 1.264-.761 3.499 1.033 1.159 .99 1.215-.25 .325-.825-.591-2.483-.914-3.685-.717-1.74 .285-2.258-.2-2.542-2.376-.197-1.504-.737 3.116-1.202 10.266-4.676 72.008 28.832 140.407 89.733 183.169 25.786 18.105 57.307 30.417 89.302 34.881 14.606 2.038 48.183 1.545 61.132-.898 39.559-7.463 71.411-22.624 100.96-48.056 39.128-33.676 64.117-79.692 70.81-130.397 1.912-14.485 1.912-40.913 0-55.398-8.267-62.629-44.691-118.27-99.788-152.434-29.535-18.314-70.347-29.929-102.576-29.192-4.469 .102-5.924 .331-3.501 .552M252.684 71.548c-.449 2.776-1.189 5.651-1.645 6.389-.541 .876-4.371 1.641-11.038 2.204-32.878 2.78-65.86 15.281-91.501 34.681-23.532 17.803-42.775 41.329-55.65 68.034l-5.957 12.355-4.696-.699c-2.583-.384-4.472-.475-4.197-.2 .275 .275 14.45 5.224 31.5 10.999 17.05 5.775 47.425 16.212 67.5 23.192 20.075 6.98 39.779 13.818 43.787 15.197 5.097 1.753 7.021 2.85 6.403 3.653-.487 .631-5.683 7.549-11.547 15.374l-10.661 14.226-13.241-8.111c-7.246-4.439-14.493-8.876-21.741-13.311-4.675-2.86-24.025-14.863-43-26.674-42.304-26.333-42.034-26.169-42.418-25.721-.657 .766-3.566 10.662-5.103 17.364-6.027 26.278-5.863 58.355 .434 84.869 6.521 27.457 24.215 60.043 43.889 80.827l3.499 3.697-3.15 3.588c-1.733 1.974-3.151 3.877-3.151 4.23 0 .353 5.063-4.717 11.25-11.266 6.187-6.549 31.303-32.616 55.812-57.926 24.509-25.31 49.649-51.526 55.866-58.256 6.588-7.133 11.777-11.963 12.438-11.579 .624 .363 .349-.238-.611-1.335-1.629-1.863-1.762-8.24-2-96.422-.144-53.223-.611-92.224-1.071-89.379M259 81.288c0 .709 1.357 8.696 3.015 17.75 1.658 9.054 4.15 23.212 5.536 31.462 2.315 13.772 14.898 83.27 15.946 88.072 .321 1.473-2.876 6.637-11.068 17.874-6.335 8.691-10.711 15.479-9.724 15.084 2.523-1.01 116.638-39.563 146.591-49.525 24.059-8.002 29.662-10.345 18.675-7.809-4.236 .978-5.414 .976-5.743-.011-1.126-3.378-10.439-21.514-14.218-27.685-12.939-21.136-32.78-41.959-54.096-56.774-14.381-9.995-35.087-19.424-53.297-24.271-17.738-4.721-41.617-7.112-41.617-4.167M411 210.814c-7.987 4.96-15.987 9.9-24 14.818-10.338 6.342-20.671 12.692-31 19.05-12.095 7.443-24.196 14.875-36.304 22.297-12.329 7.553-16.652 10.695-16.229 11.796 .588 1.532 16.001 23.635 50.016 71.725 28.032 39.631 34.791 49.56 34.163 50.187-.31 .31-6.544-3.167-13.854-7.725-34.785-21.691-90.417-57.106-108.668-69.177l-10.376-6.863-6.624 4.005c-3.643 2.203-12.128 7.508-18.856 11.789-9.323 5.924-18.656 11.83-28 17.72-11.607 7.328-23.197 14.684-34.768 22.068-10.45 6.672-22.244 14.126-26.209 16.563-3.965 2.438-7.228 4.974-7.25 5.635-.022 .661 3.221 3.949 7.209 7.308 30.695 25.855 67.014 40.131 108.392 42.604 6.776 .406 10.949 1.029 10.173 1.521-.833 .529-.896 .84-.172 .85 1.655 .022 2.391 2.593 1.714 5.981-.565 2.824-.839 2.959-6.723 3.297l-6.134 .352 7.144 .192c31.812 .858 70.863-10.166 101.3-28.598 45.941-27.819 80.054-78.123 89.173-131.493 1.107-6.481 1.82-12.781 1.584-14-.302-1.562-.469-1.257-.565 1.034-.106 2.543-.573 3.25-2.146 3.25-1.105 0-2.78 .9-3.722 2-.942 1.1-2.255 2-2.919 2-.663 0-1.995 .788-2.958 1.75-1.67 1.667-1.718 1.631-1.022-.75 .403-1.375 .984-11.05 1.293-21.5 .425-14.383 .173-21.916-1.035-31-1.704-12.816-7.469-35.65-9.127-36.152-.55-.167-6.625 3.193-13.5 7.466",
        scale = 0.82f,
        translateX = 190.2172f,
        translateY = 78.5864f,
        delaySec = 0.00f,
        durationSec = 1.25f,
        strokeWidth = 2.6f,
        isEmblem = true,
        evenOdd = true
    ),
    // S
    BrandPathSpec(
        pathData = "M 36.72 131.29 Q 28.34 131.29 20.77 129.01 Q 13.2 126.73 8.34 123.5 L 9.23 103.51 L 16.58 103.51 L 19.22 120.71 Q 23.34 123.06 27.23 124.09 Q 31.13 125.12 36.42 125.12 Q 47.3 125.12 53.91 120.19 Q 60.53 115.27 60.53 106.01 Q 60.53 98.66 56.05 94.32 Q 51.56 89.98 40.98 85.87 L 35.39 83.52 Q 23.93 78.96 17.31 72.2 Q 10.7 65.44 10.7 54.7 Q 10.7 46.18 14.96 40.37 Q 19.22 34.57 26.43 31.48 Q 33.63 28.39 42.45 28.39 Q 50.09 28.39 55.83 30.38 Q 61.56 32.36 66.41 35.89 L 65.67 54.7 L 58.18 54.7 L 55.53 38.09 Q 52.3 36.18 48.99 35.45 Q 45.68 34.71 41.86 34.71 Q 32.89 34.71 26.87 39.12 Q 20.84 43.53 20.84 52.21 Q 20.84 59.41 25.4 64.04 Q 29.95 68.67 38.04 71.9 L 43.92 74.11 Q 58.91 79.99 64.87 86.82 Q 70.82 93.66 70.82 103.95 Q 70.82 112.48 66.41 118.58 Q 62 124.68 54.36 127.98 Q 46.71 131.29 36.72 131.29 Z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.4f,
        delaySec = 0.50f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false
    ),
    // o
    BrandPathSpec(
        pathData = "M 117.42 131.14 Q 109.04 131.14 101.4 127.18 Q 93.75 123.21 88.97 115.12 Q 84.2 107.04 84.2 94.84 Q 84.2 82.49 88.97 74.26 Q 93.75 66.02 101.4 61.83 Q 109.04 57.64 117.42 57.64 Q 125.8 57.64 133.37 61.83 Q 140.94 66.02 145.79 74.26 Q 150.64 82.49 150.64 94.84 Q 150.64 107.04 145.79 115.12 Q 140.94 123.21 133.37 127.18 Q 125.8 131.14 117.42 131.14 Z M 117.42 125.56 Q 127.71 125.56 133.44 117.69 Q 139.17 109.83 139.17 94.84 Q 139.17 79.69 133.44 71.54 Q 127.71 63.38 117.42 63.38 Q 107.13 63.38 101.4 71.54 Q 95.66 79.69 95.66 94.84 Q 95.66 109.83 101.4 117.69 Q 107.13 125.56 117.42 125.56 Z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.39f,
        delaySec = 0.58f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false,
        evenOdd = true
    ),
    // r
    BrandPathSpec(
        pathData = "M 163.72 129.23 L 163.72 124.53 L 175.04 122.77 Q 175.19 117.18 175.26 110.27 Q 175.34 103.36 175.34 98.36 L 175.34 91.31 Q 175.34 84.84 175.26 79.99 Q 175.19 75.14 174.9 70.43 L 162.69 69.55 L 162.69 64.99 L 182.25 57.94 L 184.3 59.26 L 185.63 76.9 Q 189.15 68.08 195.25 62.86 Q 201.36 57.64 207.68 57.64 Q 211.06 57.64 214 59.11 Q 216.94 60.58 217.97 62.79 Q 217.97 71.76 210.47 71.76 Q 208.12 71.76 206.06 70.73 Q 204 69.7 201.94 67.93 L 200.18 66.46 Q 190.62 72.34 185.63 86.31 L 185.63 98.36 Q 185.63 103.36 185.7 110.2 Q 185.77 117.03 185.92 122.62 L 198.42 124.53 L 198.42 129.23 Z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.39f,
        delaySec = 0.66f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false
    ),
    // e
    BrandPathSpec(
        pathData = "M 259.57 131.14 Q 244.43 131.14 235.17 121.88 Q 225.9 112.62 225.9 95.13 Q 225.9 83.81 230.39 75.43 Q 234.87 67.05 242.37 62.35 Q 249.87 57.64 258.83 57.64 Q 266.77 57.64 272.94 61.1 Q 279.12 64.55 282.65 70.8 Q 286.17 77.05 286.17 85.57 Q 286.17 88.07 285.88 90.13 Q 285.59 92.19 285.15 93.81 L 236.64 93.81 Q 236.78 108.51 243.69 115.78 Q 250.6 123.06 262.21 123.06 Q 275.88 123.06 284.41 113.5 L 287.06 115.71 Q 282.5 122.77 276.18 126.96 Q 269.86 131.14 259.57 131.14 Z M 258.83 63.38 Q 253.69 63.38 248.91 66.17 Q 244.13 68.96 240.9 74.48 Q 237.66 79.99 236.93 88.51 L 268.24 88.51 Q 272.94 88.51 274.49 86.53 Q 276.03 84.55 276.03 81.31 Q 276.03 73.08 271.4 68.23 Q 266.77 63.38 258.83 63.38 Z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.39f,
        delaySec = 0.74f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false,
        evenOdd = true
    ),
    // n
    BrandPathSpec(
        pathData = "M 344.53 129.23 L 344.53 124.53 L 356.15 122.77 Q 356.29 117.18 356.37 110.42 Q 356.44 103.66 356.44 98.36 L 356.44 85.13 Q 356.44 74.7 353.21 70.65 Q 349.97 66.61 343.5 66.61 Q 338.51 66.61 333.14 68.96 Q 327.78 71.32 321.31 77.34 L 321.31 98.36 Q 321.31 103.36 321.38 110.27 Q 321.45 117.18 321.6 122.77 L 332.19 124.53 L 332.19 129.23 L 299.26 129.23 L 299.26 124.53 L 310.72 122.77 Q 310.87 117.18 310.94 110.27 Q 311.02 103.36 311.02 98.36 L 311.02 91.31 Q 311.02 84.84 310.94 79.99 Q 310.87 75.14 310.58 70.43 L 298.38 69.55 L 298.38 64.99 L 317.93 57.94 L 319.98 59.26 L 321.01 71.76 Q 327.04 65.14 334.17 61.39 Q 341.3 57.64 348.06 57.64 Q 357.18 57.64 361.88 63.82 Q 366.58 69.99 366.58 84.25 L 366.58 98.36 Q 366.58 103.66 366.66 110.42 Q 366.73 117.18 366.88 122.77 L 377.61 124.53 L 377.61 129.23 Z",
        scale = 1f,
        translateX = 119.99f,
        translateY = 517.39f,
        delaySec = 0.82f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false
    ),
    // A
    BrandPathSpec(
        pathData = "M 473.89 129.23 L 473.89 124.09 L 488.89 122.47 L 480.07 96.16 L 445.23 96.16 L 436.56 122.32 L 450.52 124.09 L 450.52 129.23 L 418.03 129.23 L 418.03 124.09 L 430.38 122.47 L 461.55 29.71 L 469.19 29.71 L 500.79 122.77 L 512.85 124.09 L 512.85 129.23 Z M 447.14 90.28 L 478.16 90.28 L 462.72 43.83 Z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.4f,
        delaySec = 0.90f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false,
        evenOdd = true
    ),
    // i stem
    BrandPathSpec(
        pathData = "M519.76 129.23l0-4.7 11.61-1.76q.15-5.59 .22-12.5 .07-6.91 .07-11.91l0-7.05q0-6.47-.07-11.32-.07-4.85-.37-9.56l-12.2-.88 0-4.56 21.32-7.05 1.91 1.32-.3 19.11 0 19.99q0 5 .08 11.91 .07 6.91 .22 12.5l10.58 1.76 0 4.7z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.4f,
        delaySec = 0.98f,
        durationSec = 1.15f,
        strokeWidth = 2.18f,
        isEmblem = false
    ),
    // i dot
    BrandPathSpec(
        pathData = "M535.78 41.18q-3.53 0-6.03-2.2-2.5-2.21-2.5-5.88 0-3.53 2.5-5.88 2.5-2.36 6.03-2.36 3.38 0 5.95 2.36 2.58 2.35 2.58 5.88 0 3.67-2.58 5.88-2.57 2.2-5.95 2.2z",
        scale = 1f,
        translateX = 120f,
        translateY = 517.4f,
        delaySec = 1.04f,
        durationSec = 1.10f,
        strokeWidth = 2.18f,
        isEmblem = false
    )
)
