package com.meridian11.books.bentobar.bar

import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.data.ColorMode
import com.meridian11.books.bentobar.data.Pill
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.data.TextSize
import com.meridian11.books.bentobar.data.spacingDp

/**
 * The strip's colours: unified, event-driven color sampling with a single debounced scheduler
 * (no polling loop and no competing schedulers). Respects Android's minimum screenshot interval
 * ([MIN_SHOT_GAP_MS]), preserves hysteresis ([lastLightBar]) across readings, and optionally takes
 * one settle re-check ([SETTLE_RECHECK_MS]) when a transparent bar's clock hasn't finished fading yet.
 */
internal class ColorReader(
    private val context: Context,
    private val main: Handler,
    private val facts: Facts,
    private val updateLiveLook: Boolean = true,
    private val tag: String = BarService.TAG,
    private val shoot: (BarSnapshot, Boolean?, (BarColors?, Int?) -> Unit) -> Unit,
) {
    /** What the reader asks of the strip's controller, each time it needs it. */
    interface Facts {
        val started: Boolean
        val onScreen: Boolean
        /** No strip is on view: none is measured with something to draw, so every window of ours is invisible. No reading then. */
        val empty: Boolean
        val interactive: Boolean
        val snapshot: BarSnapshot?
    }

    private val watch = ColorWatch()
    private var sampled: BarColors? = null
    private var lastLightBar: Boolean? = null
    private var lastColor: ColorMode? = null
    private var lastShotAt = 0L
    private var inFlight = false
    private var inFlightSince = 0L
    private var shotSeq = 0
    private var owedOnShow = false
    private var pendingFollowUp = false
    private var consecutiveNothing = 0
    private val sample = Runnable { sampleColor() }

    /** Read by the strip's composition. */
    val look = mutableStateOf(StripLook(Color.White, true, TextSize.DEFAULT, 10.dp, Pill.NONE))

    // A live wallpaper can report new colours: debounce 180 ms and sample once.
    private val wallpaper = WallpaperManager.OnColorsChangedListener { _, _ -> scheduleDebounced() }

    fun start() {
        runCatching { WallpaperManager.getInstance(context).addOnColorsChangedListener(wallpaper, main) }
    }

    fun stop() {
        runCatching { WallpaperManager.getInstance(context).removeOnColorsChangedListener(wallpaper) }
        main.removeCallbacks(sample)
        inFlight = false
        inFlightSince = 0L
        shotSeq++
        pendingFollowUp = false
        owedOnShow = false
    }

    /**
     * Unified event-driven debounced color check (~180 ms default).
     * Cancels any previously queued check and enforces [MIN_SHOT_GAP_MS] so back-to-back events
     * never collide with Android's screenshot rate limit.
     */
    fun scheduleDebounced(delayMs: Long = FAST_DEBOUNCE_MS, followUp: Boolean = true) {
        if (!facts.started || !facts.onScreen || !Store.config.value.color.reads) return
        if (facts.empty) {
            owedOnShow = true
            return
        }
        pendingFollowUp = followUp && Store.config.value.keepChecking
        val now = SystemClock.uptimeMillis()
        val gapLeft = (lastShotAt + MIN_SHOT_GAP_MS - now).coerceAtLeast(0L)
        val wait = maxOf(delayMs, gapLeft)
        main.removeCallbacks(sample)
        main.postDelayed(sample, wait)
    }

    /** Event trigger from [BarService] (new bar window, strip back on screen): routed into the unified debounced scheduler. */
    fun readSoon(@Suppress("UNUSED_PARAMETER") cause: ColorWatch.Cause, firstMs: Long = FAST_DEBOUNCE_MS) =
        scheduleDebounced(firstMs.coerceAtMost(FAST_DEBOUNCE_MS), followUp = true)

    /** Neighbour window settled or left: routed into the unified debounced scheduler. */
    fun windowsMoved() = scheduleDebounced(FAST_DEBOUNCE_MS, followUp = true)

    /** The layout changed: colour back to "Match the status bar" (or its opposite) reads the bar right away. */
    fun onConfig() {
        Store.config.value.color.let {
            if (it != lastColor) {
                if (it.reads && lastColor != null) scheduleDebounced(100L, followUp = true)
                lastColor = it
            }
        }
    }

    /** The strip left the screen: cancel any pending reading; its return will ask again. */
    fun stripLeft() { watch.clear(); main.removeCallbacks(sample); pendingFollowUp = false; owedOnShow = false }

    /** No strip on view any more: pause readings; back on view: run any owed reading. */
    fun contentChanged(empty: Boolean) {
        if (!facts.started || !facts.onScreen) return
        if (empty) {
            main.removeCallbacks(sample)
            owedOnShow = true
        } else if (owedOnShow) {
            owedOnShow = false
            scheduleDebounced(FAST_DEBOUNCE_MS, followUp = true)
        }
    }

    /** A reading out of turn, for the test hook. */
    fun sampleNow() = sampleColor()

    private fun sampleColor() {
        if (!facts.started || !facts.onScreen || !facts.interactive) {
            pendingFollowUp = false
            return
        }
        if (facts.empty) {
            owedOnShow = true
            return
        }
        val s = facts.snapshot
        if (s == null || !Store.config.value.color.reads) {
            pendingFollowUp = false
            return applyLook()
        }
        val now = SystemClock.uptimeMillis()
        if (inFlight && now - inFlightSince < IN_FLIGHT_TIMEOUT_MS) {
            // One shot is already in progress; re-queue once after the minimum interval.
            main.removeCallbacks(sample)
            main.postDelayed(sample, MIN_SHOT_GAP_MS)
            return
        }
        if (inFlight) Log.w(tag, "status bar colour sample timed out; recovering")
        inFlight = true
        inFlightSince = now
        lastShotAt = now
        val seq = ++shotSeq
        val allowFollowUp = pendingFollowUp
        pendingFollowUp = false
        shoot(s, lastLightBar) { colors, failed ->
            main.post {
                if (seq != shotSeq) return@post
                inFlight = false
                if (!facts.started) return@post
                if (failed != null) {
                    Log.i(tag, "status bar colour sample failed ($failed)")
                    onSample(null, allowFollowUp)
                } else {
                    onSample(colors, allowFollowUp)
                }
            }
        }
    }

    private fun onSample(c: BarColors?, allowFollowUp: Boolean) {
        val result = ColorWatch.result(sampled, c)
        when (result) {
            ColorWatch.Result.CHANGED -> {
                consecutiveNothing = 0
                sampled = c
                c?.text?.let { lastLightBar = it == Contrast.DARK_TEXT }
                applyLook()
            }
            ColorWatch.Result.SAME -> {
                consecutiveNothing = 0
            }
            ColorWatch.Result.NOTHING -> {
                consecutiveNothing++
                if (consecutiveNothing >= GIVE_UP) {
                    if (Store.config.value.keepChecking && sampled != null) {
                        Log.i(tag, "no status bar colour reading, keeping the last one")
                    } else {
                        Log.i(tag, "no status bar colour reading, using theme and wallpaper hints")
                        sampled = null
                        lastLightBar = null
                        applyLook()
                    }
                }
            }
        }
        if (!facts.onScreen) return
        // Single settle re-check (~380 ms later) when the first fast read saw no change yet
        // (e.g. a transparent One UI status bar whose clock hadn't finished fading at +180 ms).
        if (allowFollowUp && result != ColorWatch.Result.CHANGED) {
            scheduleDebounced(SETTLE_RECHECK_MS, followUp = false)
        }
        Log.i(
            tag,
            "read ${c?.let { "text=${it.text?.let(::hex)} bg=${it.background?.let(::hex)}" } ?: "nothing"} (${result.name.lowercase()})",
        )
    }

    /** No sample: a dark system theme means a dark bar on Googlebooks; otherwise the wallpaper decides. */
    private fun fallbackText(): Color {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        if (night) return Color.White
        val hints = runCatching { WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.colorHints }.getOrNull() ?: 0
        return if (hints and android.app.WallpaperColors.HINT_SUPPORTS_DARK_TEXT != 0) Contrast.DARK_TEXT else Color.White
    }

    fun applyLook() {
        val cfg = Store.config.value
        val bg = if (cfg.color.reads) sampled?.background else null
        val text = when (cfg.color) {
            ColorMode.LIGHT -> Color.White
            ColorMode.DARK -> Contrast.DARK_TEXT
            ColorMode.AUTO, ColorMode.OPPOSITE -> sampled?.text ?: bg?.let { Contrast.readableOn(it) } ?: fallbackText()
        }
        val matched = Contrast.resolve(text, bg)
        val live = if (cfg.color == ColorMode.OPPOSITE) Contrast.opposite(matched) else matched
        if (updateLiveLook) BarLook.current.value = live
        look.value = StripLook(live.fg, live.barDark, cfg.textSize, cfg.spacingDp.dp, cfg.pill, live.background)
        Log.i(tag, "look ${cfg.color.name.lowercase()} fg=${hex(live.fg)} bg=${bg?.let { hex(it) } ?: "transparent"} dark=${live.barDark} " +
            "contrast=${"%.1f".format(java.util.Locale.ROOT, Contrast.ratio(live.fg, live.background))}")
    }

    private fun hex(c: Color) = "#%06X".format(java.util.Locale.ROOT, c.toArgb() and 0xFFFFFF)

    companion object {
        /** Event-driven debounce delay (ms) so app/theme transitions settle before sampling. */
        const val FAST_DEBOUNCE_MS = 180L
        /** Single follow-up delay (ms) if the first read caught a transparent status bar mid-fade. */
        const val SETTLE_RECHECK_MS = 380L
        /** Minimum spacing (ms) between Binder screenshot calls (Android rejects calls < 333 ms apart). */
        const val MIN_SHOT_GAP_MS = 360L
        /** Safety timeout (ms) if Android drops a screenshot callback when the status bar window disappears. */
        const val IN_FLIGHT_TIMEOUT_MS = 2_000L
        private const val GIVE_UP = 3
    }
}
