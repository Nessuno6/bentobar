package com.meridian11.books.bentobar.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlin.math.roundToInt

/**
 * Shared backdrop layer recorded from the scrolling content under floating One UI 9 chrome.
 * On hardware-accelerated canvases (Android 17 devices), floating pills and progressive edge veils
 * blur the recorded content behind them at [ONEUI_GLASS_BLUR_DP]; on software canvases or when
 * reduced motion / no-blur fallback is active, they fall back to One UI 9's 0.92 alpha surface.
 */
@Stable
class OneUiBackdropState(val layer: GraphicsLayer) {
    var originInRoot: Offset = Offset.Zero
    var hasContent: Boolean = false
    internal var isRecording: Boolean = false
}

val LocalOneUiBackdrop = compositionLocalOf<OneUiBackdropState?> { null }

/** One UI 9 in-app glass tokens (references/05 §A, §B). */
internal object OneUiGlassTokens {
    val BlurRadius = 24.dp
    val ElevationMd = 4.dp
    val EdgeVeilTopExtra = 35.dp
    val EdgeVeilBottom = 117.dp
    val GoToTopSize = 40.dp
    val TopPillHeight = 48.dp
    val BottomNavHeight = 56.dp
    val InputPillHeight = 46.dp
    val GlassFillLight = Color(0xCCFCFCFF)
    val GlassFillDark = Color(0xCC3A3A3D)
    val GlassDarkFloatingTint = Color(0x1AFFFFFF)
    val GlassFallbackLight = Color(0xEBFCFCFF) // 0.92 alpha no-blur fallback
    val GlassFallbackDark = Color(0xEB3A3A3D)  // 0.92 alpha no-blur fallback
    val RimLight = Color(0x0D000000)
    val RimDark = Color(0x1FFFFFFF)
    val SelectedCapsuleLight = Color(0x21000000)
    val SelectedCapsuleDark = Color(0x3DFFFFFF)
}

@Composable
fun rememberOneUiBackdropState(): OneUiBackdropState {
    val layer = rememberGraphicsLayer()
    return remember(layer) { OneUiBackdropState(layer) }
}

/** Records this composable's rendered content into [backdrop] so floating One UI 9 glass can blur behind it. */
fun Modifier.oneUiBackdropSource(backdrop: OneUiBackdropState): Modifier = this
    .onGloballyPositioned { coords -> backdrop.originInRoot = coords.positionInRoot() }
    .drawWithContent {
        if (drawContext.canvas.nativeCanvas.isHardwareAccelerated && size.width > 0f && size.height > 0f && !backdrop.isRecording) {
            backdrop.isRecording = true
            try {
                backdrop.layer.record(IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))) {
                    this@drawWithContent.drawContent()
                }
            } finally {
                backdrop.isRecording = false
            }
            backdrop.hasContent = true
            drawLayer(backdrop.layer)
        } else {
            backdrop.hasContent = false
            drawContent()
        }
    }

/**
 * One UI 9 in-app glass surface for floating chrome (bottom nav pill, top action pill, bottom input pill,
 * go-to-top button): 24dp backdrop blur + 80% glass fill (+ dark floating tint) + 1px rim + light-only 4dp shadow.
 * Falls back cleanly to 0.92 alpha solid-translucent fill when hardware blur is unavailable or animations are off.
 */
fun Modifier.oneUiGlass(
    shape: Shape = CircleShape,
    elevation: Dp = OneUiGlassTokens.ElevationMd,
): Modifier = composed {
    val c = Bento.colors
    val backdrop = LocalOneUiBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var myOrigin by remember { mutableStateOf(Offset.Zero) }
    val fill = if (c.dark) OneUiGlassTokens.GlassFillDark else OneUiGlassTokens.GlassFillLight
    val fallback = if (c.dark) OneUiGlassTokens.GlassFallbackDark else OneUiGlassTokens.GlassFallbackLight
    val rimBrush = if (c.dark) Brush.verticalGradient(listOf(OneUiGlassTokens.RimDark, Color.Transparent))
    else Brush.linearGradient(listOf(OneUiGlassTokens.RimLight, OneUiGlassTokens.RimLight))

    this
        .shadow(
            elevation = if (c.dark) 0.dp else elevation,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.06f),
            spotColor = Color.Black.copy(alpha = 0.10f),
        )
        .onGloballyPositioned { coords -> myOrigin = coords.positionInRoot() }
        .clip(shape)
        .drawBehind {
            val useBlur = backdrop != null && backdrop.hasContent && !backdrop.isRecording && !Motion.off &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                size.width > 0f && size.height > 0f
            if (useBlur) {
                val r = OneUiGlassTokens.BlurRadius.toPx()
                blurLayer.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                val dx = backdrop.originInRoot.x - myOrigin.x
                val dy = backdrop.originInRoot.y - myOrigin.y
                blurLayer.record(IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))) {
                    drawRect(c.surface)
                    translate(left = dx, top = dy) { drawLayer(backdrop.layer) }
                }
                drawLayer(blurLayer)
                drawRect(fill)
                if (c.dark) drawRect(OneUiGlassTokens.GlassDarkFloatingTint)
            } else {
                drawRect(fallback)
                if (c.dark) drawRect(OneUiGlassTokens.GlassDarkFloatingTint)
            }
        }
        .border(1.dp, rimBrush, shape)
}

/**
 * One UI 9 top progressive edge veil (status bar + 35dp): vertical progressive blur + background scrim
 * fading smoothly from the top edge so full-bleed content softens behind the status bar and top chrome.
 */
@Composable
fun OneUiTopEdgeVeil(
    modifier: Modifier = Modifier,
    topInsets: WindowInsets = WindowInsets(0),
    extraHeight: Dp = OneUiGlassTokens.EdgeVeilTopExtra,
) {
    val bg = Bento.colors.surface
    val backdrop = LocalOneUiBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var myOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val topInsetPx = topInsets.getTop(density).toFloat()
    val mask = remember {
        Brush.verticalGradient(0f to Color.Black, 0.55f to Color.Black.copy(alpha = 0.65f), 1f to Color.Transparent)
    }

    Column(
        modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords -> myOrigin = coords.positionInRoot() }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                val useBlur = backdrop != null && backdrop.hasContent && !backdrop.isRecording && !Motion.off &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                    size.width > 0f && size.height > 0f
                if (useBlur) {
                    val r = OneUiGlassTokens.BlurRadius.toPx()
                    blurLayer.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    val dx = backdrop.originInRoot.x - myOrigin.x
                    val dy = backdrop.originInRoot.y - myOrigin.y
                    blurLayer.record(IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))) {
                        drawRect(bg)
                        translate(left = dx, top = dy) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(blurLayer)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
                val h = size.height.coerceAtLeast(1f)
                val insetStop = (topInsetPx / h).coerceIn(0f, 0.7f)
                val midStop = insetStop + (1f - insetStop) * 0.5f
                drawRect(
                    Brush.verticalGradient(
                        0f to bg,
                        insetStop to bg,
                        midStop to bg.copy(alpha = 0.65f),
                        1f to bg.copy(alpha = 0f),
                    ),
                )
            },
    ) {
        Box(Modifier.windowInsetsTopHeight(topInsets))
        Box(Modifier.height(extraHeight))
    }
}

/**
 * One UI 9 bottom progressive edge veil (117dp): vertical progressive blur + background scrim ramping
 * toward the bottom edge behind the floating navigation pill.
 */
@Composable
fun OneUiBottomEdgeVeil(
    modifier: Modifier = Modifier,
    height: Dp = OneUiGlassTokens.EdgeVeilBottom,
) {
    val bg = Bento.colors.surface
    val backdrop = LocalOneUiBackdrop.current
    val blurLayer = rememberGraphicsLayer()
    var myOrigin by remember { mutableStateOf(Offset.Zero) }
    val scrim = remember(bg) {
        Brush.verticalGradient(0f to bg.copy(alpha = 0f), 0.58f to bg.copy(alpha = 0.58f), 1f to bg)
    }
    val mask = remember {
        Brush.verticalGradient(0f to Color.Transparent, 0.58f to Color.Black.copy(alpha = 0.65f), 1f to Color.Black)
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .onGloballyPositioned { coords -> myOrigin = coords.positionInRoot() }
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                val useBlur = backdrop != null && backdrop.hasContent && !backdrop.isRecording && !Motion.off &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                    size.width > 0f && size.height > 0f
                if (useBlur) {
                    val r = OneUiGlassTokens.BlurRadius.toPx()
                    blurLayer.renderEffect = BlurEffect(r, r, TileMode.Clamp)
                    val dx = backdrop.originInRoot.x - myOrigin.x
                    val dy = backdrop.originInRoot.y - myOrigin.y
                    blurLayer.record(IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))) {
                        drawRect(bg)
                        translate(left = dx, top = dy) { drawLayer(backdrop.layer) }
                    }
                    drawLayer(blurLayer)
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
                drawRect(scrim)
            },
    )
}

/**
 * One UI 9 go-to-top button: 40dp glass circle, chevron-up icon, fades and scales in (200ms)
 * once the user has scrolled down, sitting 8dp above the floating bottom bar.
 */
@Composable
fun OneUiGoToTop(
    visible: Boolean,
    description: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(Motion.spec(tween(Motion.GO_TO_TOP, easing = Motion.easing))) +
            scaleIn(Motion.spec(tween(Motion.GO_TO_TOP, easing = Motion.easing)), initialScale = 0.8f),
        exit = fadeOut(Motion.spec(tween(Motion.SHORT, easing = Motion.easing))) +
            scaleOut(Motion.spec(tween(Motion.SHORT, easing = Motion.easing)), targetScale = 0.8f),
    ) {
        Box(
            Modifier
                .recoil(interaction, 0.96f)
                .size(OneUiGlassTokens.GoToTopSize)
                .oneUiGlass(CircleShape)
                .clickable(interaction, indication = null, role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            SymIcon(Sym.EXPAND_LESS, size = 20.sp, color = Bento.colors.ink, contentDescription = description)
        }
    }
}
