package com.meridian11.books.bentobar.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import com.meridian11.books.bentobar.data.Store

/**
 * BentoBar's own motion, read in one place: the popups, the strip's highlight, items appearing, a drag. "No
 * animations" (Look) stops all of it, as the system's "Remove animations" does: popups are whole at once and gone at
 * once, the highlight jumps. Tolerances (a grace after the pointer leaves, a guard against a double click) stay.
 */
object Motion {
    /**
     * The settings window's times, in milliseconds, as its design gives them. Things travel there and don't fade: a
     * fade only goes with a move. Every one of them is run through [spec], and Compose stretches it by the system's
     * animator scale, so "No animations" and the system's "Remove animations" both make it happen at once.
     */
    /** A row picked up rises and takes its shadow; over the preview it becomes the item's chip, and a chip a row. */
    const val LIFT = 150
    /** The rows around a move make room; a segment's raised part and the tabs' indicator travel. */
    const val NEIGHBOURS = 200
    /** A dropped row settles; the panel's content slides in from the side it turned to. */
    const val SETTLE = 200
    /** A row that was not dropped anywhere travels back where it came from. */
    const val BACK = 200
    /** An area starts or closes: the rows travel to their lanes, or back into the one list. */
    const val AREA = 250
    /** One UI 9 switch thumb travel (250ms, default easing). */
    const val SWITCH = 250
    /** One UI 9 go-to-top entrance (200ms) and quick fade exit (150ms). */
    const val GO_TO_TOP = 200
    const val SHORT = 150
    /** One UI 9 page push (450ms) and pop (400ms). */
    const val PAGE_PUSH = 450
    const val PAGE_POP = 400
    /**
     * A note with Undo (a removed row's slip, a closed or removed area's, the library's "Added", Look's line) stands
     * this long, then only the note goes: the change can still be undone. [NoteClock] says what holds it meanwhile.
     */
    const val NOTE = 3000

    /** "No animations" is set. */
    val off: Boolean get() = Store.config.value.noAnimations

    /** The scale every duration is stretched by: 0 (nothing moves) with "No animations" or the system's Remove animations. */
    fun scale(context: Context): Float = if (off) 0f else runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }.getOrDefault(1f)

    /** One UI 9 default decelerate-dominant easing (`cubic-bezier(0.22, 0.25, 0, 1)`). */
    val easing = CubicBezierEasing(0.22f, 0.25f, 0f, 1f)
    /** One UI 9 page-push easing (`cubic-bezier(0.22, 0.5, 0, 1)`). */
    val pushEasing = CubicBezierEasing(0.22f, 0.5f, 0f, 1f)
    /** One UI 9 overshoot easing for Pop tab icon animations (`cubic-bezier(0.365, 0.483, 0, 1.215)`). */
    val overshootEasing = CubicBezierEasing(0.365f, 0.483f, 0f, 1.215f)
    /** One UI 9 press recoil durations: 100ms linear press, 350ms decelerate release. */
    const val RECOIL_PRESS = 100
    const val RECOIL_RELEASE = 350
    /** One UI 9 mandatory bottom-nav icon switch micro-animation duration (350ms). */
    const val NAV_ICON = 350

    /** [spec], or straight to the end with "No animations". (The system's own scale Compose applies by itself.) */
    fun <T> spec(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = if (off) snap() else spec
}

/** One UI 9 press recoil: scales to [pressedScale] (0.96 buttons, 0.98 cards, 0.99 rows) on press, releases with One UI easing. */
fun Modifier.recoil(interaction: InteractionSource, pressedScale: Float = 0.96f): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = Motion.spec(if (pressed) tween(Motion.RECOIL_PRESS, easing = LinearEasing) else tween(Motion.RECOIL_RELEASE, easing = Motion.easing)),
        label = "recoil",
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
}
