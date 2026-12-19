package com.meridian11.books.bentobar.ui

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.bar.BarStatus
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlin.math.PI
import kotlin.math.sin

/** The settings window's three adaptive layouts (One UI 9 breakpoints: <600 compact, 600..1099 medium, >=1100 wide). */
enum class WindowClass {
    /** Below 600dp: phone portrait / cover screen / split-screen third — floating bottom glass pill, single column. */
    NARROW,
    /** 600 to 1099dp: tablet portrait / unfolded foldable / phone landscape — left navigation rail, single column. */
    MID,
    /** From 1100dp: tablet landscape / desktop — left navigation drawer + Bar list and one side panel. */
    WIDE,
}

/**
 * Adaptive window layout: one model at every size. [panelDp] is the side panel's width on WIDE windows,
 * [compactHeight] is true when the window is shorter than 480dp (e.g. phone landscape — hero headers collapse).
 */
data class WindowLayout(
    val kind: WindowClass,
    val panelDp: Int,
    val compactHeight: Boolean = false,
    val singleColumn: Boolean = kind == WindowClass.NARROW,
) {
    /** One UI 9 horizontal page margin: 10dp on compact phones, 20dp on medium, 24dp on wide. */
    val marginDp: Int get() = when (kind) {
        WindowClass.NARROW -> 10
        WindowClass.MID -> 20
        WindowClass.WIDE -> 24
    }
}

/**
 * Clearances provided by [Shell] so full-bleed scrolling pages clear the floating top and bottom chrome
 * while still scrolling smoothly underneath the progressive edge veils.
 */
data class ShellPadding(
    val top: Dp = 0.dp,
    val bottom: Dp = 24.dp,
    val hasBottomPill: Boolean = false,
)

/**
 * Computes the adaptive layout for a window [widthDp] wide (and optional [heightDp] tall) at [fontScale].
 * Breakpoints follow One UI 9 / Android 17 adaptive rules (<600 compact, 600+ left rail/drawer, 1100+ list-detail).
 */
fun windowLayout(widthDp: Int, fontScale: Float = 1f, heightDp: Int = 800): WindowLayout {
    val scale = fontScale.coerceAtLeast(1f)
    val width = (widthDp / scale).toInt()
    val short = heightDp < 480
    return when {
        width >= 1500 -> WindowLayout(WindowClass.WIDE, (420 * scale).toInt(), short, singleColumn = false)
        width >= 1100 -> WindowLayout(WindowClass.WIDE, (348 * scale).toInt(), short, singleColumn = false)
        width >= 600 -> WindowLayout(WindowClass.MID, 0, short, singleColumn = width < 760)
        else -> WindowLayout(WindowClass.NARROW, 0, short, singleColumn = true)
    }
}

/** The layout of the window a page is drawn in ([Shell] provides it). */
val LocalWindowLayout = compositionLocalOf { windowLayout(1180) }

/** Floating-chrome clearances for full-bleed scrolling content ([Shell] provides it). */
val LocalShellPadding = compositionLocalOf { ShellPadding() }

/** The navigation destinations, in order. */
val tabs: List<Page> = Page.entries

/** One UI icon glyph for each top-level destination. */
internal fun Page.glyph(): String = when (this) {
    Page.BAR -> Sym.WIDGETS
    Page.LOOK -> Sym.PALETTE
    Page.SEARCH -> Sym.SEARCH
    Page.NANO -> Sym.AUTO_AWESOME
    Page.SETUP -> Sym.SETTINGS
    Page.ABOUT -> Sym.INFO
}

/** Mandatory One UI 9 semantic tab-switch icon micro-animation archetype (references/08 §4.1). */
private enum class NavIconMotion {
    DirectionalNudge,
    Rotate,
    Ring,
    Pop,
    Tilt,
}

private fun Page.iconMotion(): NavIconMotion = when (this) {
    Page.BAR -> NavIconMotion.Pop
    Page.LOOK -> NavIconMotion.DirectionalNudge
    Page.SEARCH -> NavIconMotion.Tilt
    Page.NANO -> NavIconMotion.Pop
    Page.SETUP -> NavIconMotion.Rotate
    Page.ABOUT -> NavIconMotion.DirectionalNudge
}

/**
 * What the header's status line says: what the strip is actually doing, not just whether the service is on.
 */
@StringRes
fun statusLine(running: Boolean, enabled: Boolean, status: BarStatus, presenting: Boolean = false): Int = when {
    !running -> R.string.bar_banner_title
    !enabled -> R.string.status_hidden
    else -> when (status) {
        BarStatus.STOPPED -> R.string.status_starting
        BarStatus.NO_BAR -> R.string.status_no_bar
        BarStatus.COVERED -> R.string.status_covered
        else -> when {
            presenting -> R.string.status_presenting
            status == BarStatus.NO_ROOM -> R.string.status_no_room
            status == BarStatus.EMPTY -> R.string.status_empty
            else -> R.string.status_live
        }
    }
}

/** The dot before the status line. The line's words say the state; the dot only agrees with them. */
enum class StatusTone {
    LIVE,
    WAITING,
    STEP,
}

fun statusTone(running: Boolean, enabled: Boolean, status: BarStatus, presenting: Boolean = false): StatusTone =
    if (!running) StatusTone.STEP else if (statusLine(running, enabled, status, presenting) == R.string.status_live) StatusTone.LIVE else StatusTone.WAITING

/**
 * One UI 9 adaptive shell:
 * - Compact (<600dp): full-bleed edge-to-edge scrolling content recorded into a shared backdrop layer,
 *   softened by top & bottom progressive edge veils, with floating top glass action pill and floating
 *   56dp bottom navigation glass capsule.
 * - Medium / Wide (>=600dp): One UI 9 left navigation rail / collapsible drawer + compact top bar
 *   (respecting system caption insets) and full-height content pane.
 */
@Composable
fun Shell(
    page: Page,
    onPage: (Page) -> Unit,
    running: Boolean,
    enabled: Boolean,
    status: BarStatus,
    onEnabled: (Boolean) -> Unit,
    onTurnOn: () -> Unit,
    presenting: Boolean = false,
    insets: WindowInsets = WindowInsets.safeDrawing,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = Bento.colors
    val backdrop = rememberOneUiBackdropState()
    BoxWithConstraints(Modifier.fillMaxSize().background(c.surface)) {
        val layout = windowLayout(maxWidth.value.toInt(), LocalDensity.current.fontScale, maxHeight.value.toInt())
        val narrow = layout.kind == WindowClass.NARROW
        val insetPadding = insets.asPaddingValues()
        val topInset = insetPadding.calculateTopPadding()
        val bottomInset = insetPadding.calculateBottomPadding()
        val shellPad = if (narrow) {
            ShellPadding(
                top = topInset + COMPACT_TOP_HEIGHT,
                bottom = bottomInset + OneUiGlassTokens.BottomNavHeight + 8.dp + 16.dp,
                hasBottomPill = true,
            )
        } else {
            ShellPadding(
                top = 0.dp,
                bottom = bottomInset + Space.xl,
                hasBottomPill = false,
            )
        }
        val title = stringResource(page.title)

        CompositionLocalProvider(
            LocalWindowLayout provides layout,
            LocalShellPadding provides shellPad,
            LocalOneUiBackdrop provides backdrop,
            LocalContentColor provides c.ink,
        ) {
            if (narrow) {
                // Full-bleed edge-to-edge phone shell: content scrolls beneath progressive edge veils and floating glass pills.
                Box(Modifier.fillMaxSize()) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .oneUiBackdropSource(backdrop)
                            .windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal))
                            .semantics { paneTitle = title },
                        content = content,
                    )

                    OneUiTopEdgeVeil(
                        modifier = Modifier.align(Alignment.TopCenter),
                        topInsets = insets.only(WindowInsetsSides.Top),
                        extraHeight = COMPACT_TOP_HEIGHT,
                    )

                    OneUiBottomEdgeVeil(
                        modifier = Modifier.align(Alignment.BottomCenter),
                        height = OneUiGlassTokens.EdgeVeilBottom + bottomInset,
                    )

                    CompactFloatingTopBar(
                        page = page,
                        running = running,
                        enabled = enabled,
                        status = status,
                        presenting = presenting,
                        onEnabled = onEnabled,
                        onTurnOn = onTurnOn,
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                    )

                    BottomNavCapsule(
                        page = page,
                        onPage = onPage,
                        step = !running,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .padding(bottom = 8.dp, start = 10.dp, end = 10.dp),
                    )
                }
            } else {
                // Medium / Wide (>=600dp): One UI 9 left navigation rail / collapsible drawer + main pane.
                var drawerExpanded by rememberSaveable(layout.kind) { mutableStateOf(layout.kind == WindowClass.WIDE && !layout.compactHeight) }
                Row(
                    Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
                ) {
                    NavRailDrawer(
                        page = page,
                        onPage = onPage,
                        step = !running,
                        expanded = drawerExpanded,
                        onToggleExpanded = { drawerExpanded = !drawerExpanded },
                        modifier = Modifier.fillMaxHeight().windowInsetsPadding(insets.only(WindowInsetsSides.Bottom)),
                    )
                    Column(Modifier.weight(1f).fillMaxHeight()) {
                        WideTopBar(
                            page = page,
                            running = running,
                            enabled = enabled,
                            status = status,
                            presenting = presenting,
                            onEnabled = onEnabled,
                            onTurnOn = onTurnOn,
                            wide = layout.kind == WindowClass.WIDE,
                        )
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .oneUiBackdropSource(backdrop)
                                .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom))
                                .semantics { paneTitle = title },
                            content = content,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Compact (<600dp) floating top bar over the top progressive edge veil:
 * app mark + title + live status on the left, and a One UI 9 floating 48dp glass action pill on the right.
 */
@Composable
private fun CompactFloatingTopBar(
    page: Page,
    running: Boolean,
    enabled: Boolean,
    status: BarStatus,
    presenting: Boolean,
    onEnabled: (Boolean) -> Unit,
    onTurnOn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val line = stringResource(statusLine(running, enabled, status, presenting))
    val tone = statusTone(running, enabled, status, presenting)
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = COMPACT_TOP_HEIGHT)
            .padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mark(stringResource(R.string.app_name))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.app_name),
                style = Bento.type.heading.copy(letterSpacing = (-0.1).sp),
                color = Bento.colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Status(line, tone, Modifier.fillMaxWidth(), atEnd = false)
        }
        if (running || page != Page.SETUP) {
            Spacer(Modifier.width(Space.s))
            Box(
                Modifier
                    .heightIn(min = OneUiGlassTokens.TopPillHeight)
                    .oneUiGlass(CircleShape)
                    .padding(horizontal = if (running) 12.dp else 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Control(page, running, enabled, onEnabled, onTurnOn, compact = true)
            }
        }
    }
}

/** Compact top bar for >=600dp layouts beside the left navigation rail/drawer. */
@Composable
private fun WideTopBar(
    page: Page,
    running: Boolean,
    enabled: Boolean,
    status: BarStatus,
    presenting: Boolean,
    onEnabled: (Boolean) -> Unit,
    onTurnOn: () -> Unit,
    wide: Boolean,
) {
    val line = stringResource(statusLine(running, enabled, status, presenting))
    val tone = statusTone(running, enabled, status, presenting)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = Target.tab)
            .padding(horizontal = if (wide) Space.xl else Space.l),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(page.title),
            style = Bento.type.heading,
            color = Bento.colors.ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(Space.l))
        Status(line, tone, Modifier.weight(1f), atEnd = true)
        if (running || page != Page.SETUP) {
            Spacer(Modifier.width(if (wide) Space.l else Space.m))
            Control(page, running, enabled, onEnabled, onTurnOn, compact = false)
        }
    }
}

/**
 * One UI 9 adaptive left navigation rail / collapsible drawer (>=600dp, references/09 §2):
 * Same background as the page (separated by space, no harsh border), collapsible between a 76dp icon rail
 * and a 228dp drawer with 48dp rows and 16dp rounded-rectangle selection highlight.
 */
@Composable
private fun NavRailDrawer(
    page: Page,
    onPage: (Page) -> Unit,
    step: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = Bento.colors
    val selectedBg = if (c.dark) OneUiGlassTokens.SelectedCapsuleDark else OneUiGlassTokens.SelectedCapsuleLight
    val width by animateDpAsState(
        targetValue = if (expanded) DRAWER_WIDTH else RAIL_WIDTH,
        animationSpec = Motion.spec(tween(Motion.SWITCH, easing = Motion.easing)),
        label = "drawer-width",
    )
    val requesters = remember { tabs.map { FocusRequester() } }
    val forward = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
    val toggleInteraction = remember { MutableInteractionSource() }
    val selectedIndex = tabs.indexOf(page).coerceAtLeast(0)
    val prevIndexRef = remember { mutableIntStateOf(selectedIndex) }
    val travelDirRef = remember { mutableFloatStateOf(0f) }
    val switchTick = remember { mutableIntStateOf(0) }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex != prevIndexRef.intValue) {
            travelDirRef.floatValue = if (selectedIndex > prevIndexRef.intValue) 1f else -1f
            prevIndexRef.intValue = selectedIndex
            switchTick.intValue++
        }
    }

    Column(
        modifier
            .width(width)
            .background(c.surface)
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = Target.tab)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
        ) {
            Box(
                Modifier
                    .recoil(toggleInteraction, 0.96f)
                    .size(Target.tab)
                    .clip(CircleShape)
                    .states(toggleInteraction, radius = 999.dp)
                    .clickable(toggleInteraction, indication = null, role = Role.Button, onClick = onToggleExpanded),
                contentAlignment = Alignment.Center,
            ) {
                Mark(stringResource(R.string.app_name), side = 24.dp)
            }
            if (expanded) {
                Spacer(Modifier.width(10.dp))
                Text(
                    stringResource(R.string.app_name),
                    style = Bento.type.title.copy(letterSpacing = (-0.1).sp),
                    color = c.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(Space.s))
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            tabs.forEachIndexed { i, p ->
                val chosen = p == page
                val interaction = remember { MutableInteractionSource() }
                val navModifier = Modifier
                    .fillMaxWidth()
                    .recoil(interaction, 0.98f)
                    .focusRequester(requesters[i])
                    .onKeyEvent { e ->
                        val to = when (e.key) {
                            Key.DirectionDown, Key.DirectionRight -> i + forward
                            Key.DirectionUp, Key.DirectionLeft -> i - forward
                            Key.MoveHome -> 0
                            Key.MoveEnd -> tabs.lastIndex
                            else -> return@onKeyEvent false
                        }
                        if (e.type == KeyEventType.KeyDown && to in tabs.indices && to != i) requesters[to].requestFocus()
                        true
                    }
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (chosen) selectedBg else Color.Transparent, RoundedCornerShape(16.dp))
                    .states(interaction, radius = 16.dp, ground = !chosen)
                    .selectable(chosen, interaction, indication = null, role = Role.Tab) {
                        if (chosen) switchTick.intValue++ else onPage(p)
                    }

                if (expanded) {
                    Row(
                        navModifier
                            .heightIn(min = 48.dp)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AnimatedNavIcon(p, chosen, step, travelDirRef.floatValue, switchTick.intValue)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            stringResource(p.label),
                            style = if (chosen) Bento.type.strong else Bento.type.label,
                            color = if (chosen) c.ink else c.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Column(
                        navModifier
                            .heightIn(min = 52.dp)
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        AnimatedNavIcon(p, chosen, step, travelDirRef.floatValue, switchTick.intValue)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            stringResource(p.label),
                            style = Bento.type.navLabel.copy(fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal),
                            color = if (chosen) c.ink else c.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/**
 * One UI 9 floating glass bottom navigation capsule (references/06 §1):
 * 56dp tall, 2dp inner pad for >=5 items (4dp for <=4), 48dp selected inner capsule with jump + pulse recoil,
 * 24dp icon + 2dp gap + 10sp bold-when-selected label, max 430dp wide, 24dp backdrop blur glass.
 */
@Composable
private fun BottomNavCapsule(page: Page, onPage: (Page) -> Unit, step: Boolean, modifier: Modifier = Modifier) {
    val c = Bento.colors
    val selectedBg = if (c.dark) OneUiGlassTokens.SelectedCapsuleDark else OneUiGlassTokens.SelectedCapsuleLight
    val pad = if (tabs.size >= 5) 2.dp else 4.dp
    val selectedIndex = tabs.indexOf(page).coerceAtLeast(0)
    val prevIndexRef = remember { mutableIntStateOf(selectedIndex) }
    val travelDirRef = remember { mutableFloatStateOf(0f) }
    val switchTick = remember { mutableIntStateOf(0) }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex != prevIndexRef.intValue) {
            travelDirRef.floatValue = if (selectedIndex > prevIndexRef.intValue) 1f else -1f
            prevIndexRef.intValue = selectedIndex
            switchTick.intValue++
        }
    }
    Row(
        modifier
            .widthIn(max = 430.dp.ofText())
            .heightIn(min = OneUiGlassTokens.BottomNavHeight)
            .oneUiGlass(CircleShape)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = pad, vertical = 4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { p ->
            val chosen = p == page
            val interaction = remember { MutableInteractionSource() }
            // One UI 9 tab jump pulse: indicator jumps immediately, starts darker & slightly inset, relaxes over 350ms.
            val pulse = remember { Animatable(0f) }
            LaunchedEffect(chosen, switchTick.intValue) {
                if (chosen) {
                    pulse.snapTo(1f)
                    pulse.animateTo(0f, Motion.spec(tween(Motion.RECOIL_RELEASE, easing = Motion.easing)))
                }
            }
            Box(
                Modifier
                    .recoil(interaction, 0.96f)
                    .widthIn(min = 56.dp, max = 96.dp)
                    .heightIn(min = 48.dp)
                    .clip(CircleShape)
                    .selectable(chosen, interaction, indication = null, role = Role.Tab) {
                        if (chosen) switchTick.intValue++ else onPage(p)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (chosen) {
                    Box(
                        Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                val s = 1f - 0.04f * pulse.value
                                scaleX = s
                                scaleY = s
                            }
                            .background(
                                selectedBg.copy(alpha = (selectedBg.alpha * (1f + 1.2f * pulse.value)).coerceAtMost(0.65f)),
                                CircleShape,
                            ),
                    )
                }
                Column(
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    AnimatedNavIcon(p, chosen, step, travelDirRef.floatValue, switchTick.intValue)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(p.label),
                        style = Bento.type.navLabel.copy(fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal),
                        color = if (chosen) c.ink else c.ink2,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 * Navigation destination icon with One UI 9 mandatory 350ms semantic tab-switch micro-animation
 * (references/08 §4.1): Rotate for Setup gear, Tilt for Search, Pop for Bar/Nano, DirectionalNudge fallback.
 */
@Composable
private fun AnimatedNavIcon(page: Page, chosen: Boolean, step: Boolean, travelDir: Float, switchTick: Int) {
    val c = Bento.colors
    val iconAnim = remember { Animatable(1f) }
    val itemDir = remember { mutableFloatStateOf(0f) }
    val motion = page.iconMotion()
    LaunchedEffect(chosen, switchTick) {
        if (chosen && switchTick > 0) {
            itemDir.floatValue = travelDir
            iconAnim.snapTo(0f)
            val easing = if (motion == NavIconMotion.Pop) Motion.overshootEasing else Motion.easing
            iconAnim.animateTo(1f, Motion.spec(tween(Motion.NAV_ICON, easing = easing)))
        } else if (!chosen) {
            iconAnim.snapTo(1f)
        }
    }
    Box(
        Modifier.graphicsLayer {
            val t = iconAnim.value
            if (t == 1f) return@graphicsLayer
            when (motion) {
                NavIconMotion.Rotate -> {
                    rotationZ = -60f * (1f - t)
                }
                NavIconMotion.Ring -> {
                    transformOrigin = TransformOrigin(0.5f, 0.15f)
                    rotationZ = sin(t.coerceIn(0f, 1f) * 3f * PI.toFloat()) * (1f - t.coerceIn(0f, 1f)) * -16f
                }
                NavIconMotion.Pop -> {
                    val s = 0.88f + 0.12f * t
                    scaleX = s
                    scaleY = s
                    translationY = -2.dp.toPx() * sin(t.coerceIn(0f, 1f) * PI.toFloat())
                }
                NavIconMotion.Tilt -> {
                    val arch = sin(t.coerceIn(0f, 1f) * PI.toFloat())
                    rotationZ = -12f * arch
                    val s = 1f + 0.05f * arch
                    scaleX = s
                    scaleY = s
                }
                NavIconMotion.DirectionalNudge -> {
                    translationX = -itemDir.floatValue * 3.dp.toPx() * (1f - t)
                    val s = 0.90f + 0.10f * t
                    scaleX = s
                    scaleY = s
                }
            }
        },
    ) {
        SymIcon(page.glyph(), size = 24.sp, filled = chosen, color = if (chosen) c.ink else c.ink2)
        if (page == Page.SETUP && step) {
            Box(Modifier.align(Alignment.TopEnd).size(6.dp).background(c.warnInk, CircleShape))
        }
    }
}

@Composable
private fun Status(text: String, tone: StatusTone, modifier: Modifier, atEnd: Boolean) {
    val c = Bento.colors
    Row(modifier, horizontalArrangement = if (atEnd) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(when (tone) { StatusTone.LIVE -> c.accent; StatusTone.STEP -> c.warnInk; StatusTone.WAITING -> c.ink3 }, CircleShape))
        Spacer(Modifier.width(Space.s))
        Text(text, Modifier.weight(1f, fill = false).semantics { liveRegion = LiveRegionMode.Polite },
            style = Bento.type.small, color = c.ink2, maxLines = lines(), overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Control(
    page: Page,
    running: Boolean,
    enabled: Boolean,
    onEnabled: (Boolean) -> Unit,
    onTurnOn: () -> Unit,
    compact: Boolean = false,
) {
    when {
        running -> {
            val interaction = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .recoil(interaction, 0.96f)
                    .heightIn(min = Target.control)
                    .states(interaction, radius = 999.dp, ground = false)
                    .toggleable(enabled, interaction, indication = null, role = Role.Switch, onValueChange = onEnabled),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!compact) {
                    Text(stringResource(R.string.show_in_status_bar), style = Bento.type.small, color = Bento.colors.ink2, maxLines = 1)
                    Spacer(Modifier.width(10.dp))
                } else {
                    Text(stringResource(R.string.show_in_status_bar), style = Bento.type.help, color = Bento.colors.ink2, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                }
                SwitchMark(enabled)
            }
        }
        page != Page.SETUP -> BentoButton(stringResource(R.string.setup_turn_on), onTurnOn, kind = ButtonKind.FILLED)
    }
}

/** The app's mark, as the launcher icon draws it (`tools/logo.py`): the same in both themes. Also the disclosure's and About's, larger. */
@Composable
internal fun Mark(description: String?, side: Dp = 24.dp) {
    Canvas(Modifier.size(side).then(if (description == null) Modifier else Modifier.semantics { contentDescription = description; role = Role.Image })) {
        val u = size.width / 64f
        fun box(x: Float, y: Float, w: Float, h: Float, r: Float, color: Color) =
            drawRoundRect(color, Offset(x * u, y * u), Size(w * u, h * u), CornerRadius(r * u))
        box(0f, 0f, 64f, 64f, 16f, MARK_BOX)
        box(11f, 12f, 42f, 10f, 5f, MARK_RICE)
        drawPath(Path().apply { moveTo(19f * u, 14.5f * u); lineTo(16f * u, 17f * u); lineTo(19f * u, 19.5f * u) },
            MARK_BOX, style = Stroke(2f * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        for (x in listOf(37f, 42.5f, 48f)) drawCircle(MARK_BOX, 1.7f * u, Offset(x * u, 17f * u))
        box(11f, 26f, 19f, 27f, 5f, Color(0xFFDCE8FF))
        box(34f, 26f, 19f, 11.5f, 5f, Color(0xFFB3CEFF))
        box(34f, 41.5f, 19f, 11.5f, 5f, Color(0xFF85B0FF))
    }
}

private val COMPACT_TOP_HEIGHT = 64.dp
private val RAIL_WIDTH = 76.dp
private val DRAWER_WIDTH = 176.dp
private val MARK_BOX = Color(0xFF387AFF)
private val MARK_RICE = Color(0xFFFCFCFF)
