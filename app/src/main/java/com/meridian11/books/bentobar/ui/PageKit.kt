package com.meridian11.books.bentobar.ui

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How wide a page's one column is at most (Look, Setup, About). */
internal val PAGE_WIDTH = 760.dp

/** The share of a card's width a setting's name and help take; its choices begin where they end. */
private const val NAME_SHARE = 0.56f

/**
 * A page of settings: one column in the window's middle, [width] wide at most, that scrolls full-bleed under
 * [Shell]'s progressive edge veils. On tall compact phone windows, an optional [heroTitle] renders a One UI 9
 * scroll-collapsing hero header (~34.8% window height, auto-collapsed when height < 480dp). A One UI 9 40dp
 * go-to-top glass button appears once scrolled down.
 */
@Composable
internal fun PageColumn(
    modifier: Modifier = Modifier,
    width: Dp = PAGE_WIDTH,
    heroTitle: String? = null,
    heroSubtitle: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val layout = LocalWindowLayout.current
    val shellPad = LocalShellPadding.current
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val margin = layout.marginDp.dp
    val showGoTop by remember(scroll, density) {
        derivedStateOf { scroll.value > with(density) { 320.dp.toPx() } }
    }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val pageBackdrop = rememberOneUiBackdropState()
        val showHero = heroTitle != null && layout.kind == WindowClass.NARROW && !layout.compactHeight
        val heroHeight = (maxHeight * 0.28f).coerceIn(140.dp, 240.dp)
        val heroPx = with(density) { heroHeight.toPx().coerceAtLeast(1f) }
        val collapse by remember(scroll, heroPx) {
            derivedStateOf { (scroll.value / heroPx).coerceIn(0f, 1f) }
        }

        Box(
            Modifier
                .fillMaxSize()
                .oneUiBackdropSource(pageBackdrop)
                .verticalScroll(scroll)
                .padding(start = margin, end = margin, top = shellPad.top, bottom = shellPad.bottom),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = width).fillMaxWidth()) {
                if (showHero) {
                    Box(Modifier.fillMaxWidth().height(heroHeight), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.graphicsLayer {
                                val s = 1f - 0.35f * collapse
                                scaleX = s
                                scaleY = s
                                alpha = (1f - collapse * 1.5f).coerceIn(0f, 1f)
                            },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(heroTitle, style = Bento.type.hero, color = Bento.colors.ink, textAlign = TextAlign.Center, maxLines = 1)
                            if (heroSubtitle != null) {
                                Spacer(Modifier.height(6.dp))
                                Text(heroSubtitle, style = Bento.type.body, color = Bento.colors.ink2, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
                content()
            }
        }

        androidx.compose.runtime.CompositionLocalProvider(LocalOneUiBackdrop provides pageBackdrop) {
            OneUiGoToTop(
                visible = showGoTop,
                description = stringResource(R.string.go_to_top),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = (shellPad.bottom - 8.dp).coerceAtLeast(16.dp)),
            ) {
                scope.launch { scroll.animateScrollTo(0, Motion.spec(tween(Motion.PAGE_PUSH, easing = Motion.easing))) }
            }
        }
    }
}

/**
 * A section's title over its card, with what the section is for under it ([sub]) and one word at the row's end
 * ([end]: whether the service is on).
 */
@Composable
internal fun PageSection(title: String, sub: String? = null, end: (@Composable () -> Unit)? = null) {
    val c = Bento.colors
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 16.dp, end = Space.xs, bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = Bento.type.small.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold), color = c.ink2)
            if (end != null) {
                Spacer(Modifier.width(Space.m))
                end()
            }
        }
        if (sub != null) Text(sub, Modifier.padding(top = 2.dp), style = Bento.type.help, color = c.ink3)
    }
}

/** A card on a page: the panel's ground with the large One UI 9 26dp corners. Its rows are parted by a [RowLine]. */
@Composable
internal fun PageCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.large)).background(Bento.colors.panel, RoundedCornerShape(Radius.large)).padding(horizontal = 20.dp, vertical = Space.xs), content = content)
}

/** The hairline between two rows of a card. */
@Composable
internal fun RowLine() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(Bento.colors.line))
}

/** A setting's name with its help under it, as a row's first part. */
@Composable
private fun SettingName(name: String, help: String?, modifier: Modifier = Modifier, enabled: Boolean = true, warn: Boolean = false) {
    val c = Bento.colors
    Column(modifier) {
        Text(name, style = Bento.type.label, color = if (enabled) c.ink else c.ink3)
        if (help != null) Text(help, Modifier.padding(top = 2.dp).said(arrowInWords(help)), style = Bento.type.help, color = if (warn) c.warnInk else c.ink3)
    }
}

/**
 * One setting in a card: its [name] and [help] at the start ([helpWarn]: in the warning ink, for what went wrong),
 * [control] at the end, as wide as it is (buttons, a word).
 * In a narrow window the control goes under the name.
 */
@Composable
internal fun SettingRow(name: String, modifier: Modifier = Modifier, help: String? = null, helpWarn: Boolean = false, control: @Composable RowScope.() -> Unit) {
    if (LocalWindowLayout.current.kind == WindowClass.NARROW) Column(modifier.fillMaxWidth().padding(vertical = Space.m)) {
        SettingName(name, help, warn = helpWarn)
        // Buttons that don't fit side by side go on the next line.
        FlowRow(Modifier.padding(top = Space.s), verticalArrangement = Arrangement.spacedBy(Space.s), itemVerticalAlignment = Alignment.CenterVertically) { control() }
    } else Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingName(name, help, Modifier.weight(1f), warn = helpWarn)
        Spacer(Modifier.width(Space.l))
        control()
    }
}

/**
 * A setting with something wide beside it (a list of radio buttons, a slider): the name takes the card's first part and
 * [control] the rest, from the same line in every row. In a narrow window the control goes under the name.
 */
@Composable
internal fun WideSettingRow(name: String, modifier: Modifier = Modifier, help: String? = null, top: Boolean = true, control: @Composable () -> Unit) {
    if (LocalWindowLayout.current.kind == WindowClass.NARROW) Column(modifier.fillMaxWidth().padding(vertical = Space.m)) {
        SettingName(name, help)
        Box(Modifier.fillMaxWidth().padding(top = Space.xs)) { control() }
    } else Row(modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = Space.m), verticalAlignment = if (top) Alignment.Top else Alignment.CenterVertically) {
        // Beside a list, the name stands level with the list's first line.
        SettingName(name, help, Modifier.weight(NAME_SHARE).padding(top = if (top) Space.s else 0.dp, end = Space.xl))
        Box(Modifier.weight(1f - NAME_SHARE)) { control() }
    }
}

/** A choice of one, every value under the other as a radio button, beside the setting's name. */
@Composable
internal fun <T> ChoiceSetting(name: String, choices: List<Pair<T, String>>, selected: T?, help: String? = null, onSelect: (T) -> Unit) {
    WideSettingRow(name, help = help) {
        RadioList(choices, selected, onSelect, Modifier.fillMaxWidth().semantics { contentDescription = name })
    }
}

/** A switch with its name and help: the whole row is the switch, so a click on the words toggles it and a screen reader hears its name. */
@Composable
internal fun SwitchSetting(name: String, checked: Boolean, help: String? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Row(Modifier.fillMaxWidth().recoil(interaction, 0.99f).heightIn(min = 60.dp)
        .states(interaction, radius = Radius.medium, inset = -Space.s)
        .toggleable(checked, interaction, indication = null, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingName(name, help, Modifier.weight(1f), enabled)
        Spacer(Modifier.width(Space.l))
        SwitchMark(checked, enabled = enabled)
    }
}

/** How long typing in a [TextSetting] pauses before what is typed is saved. */
internal const val TEXT_SAVE_PAUSE_MS = 1_000L

/**
 * A text the user types in a card, beside the setting's name, saved ([onChange]) once typing pauses for
 * [TEXT_SAVE_PAUSE_MS], when the focus goes, or when the field leaves the page: not at each key, so a word half typed ("1"
 * on the way to "1:1s") is never saved, and what a change sets off happens once. Like an item's text options ([TextRow])
 * it keeps what is typed while it has the focus, since what is stored may be cleaned (words parted and trimmed), and shows
 * the stored [value] again when the focus goes. No more than [maxLength] characters can be typed.
 */
@Composable
internal fun TextSetting(name: String, value: String, modifier: Modifier = Modifier, help: String? = null, placeholder: String = "",
                         maxLength: Int = 1_000, onChange: (String) -> Unit) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    var focused by remember { mutableStateOf(false) }
    // Typed and not saved yet: each key starts the pause again.
    var unsaved by remember { mutableStateOf<String?>(null) }
    val save by rememberUpdatedState(onChange)
    fun flush() { unsaved?.let { unsaved = null; save(it) } }
    LaunchedEffect(unsaved) { if (unsaved != null) { delay(TEXT_SAVE_PAUSE_MS); flush() } }
    DisposableEffect(Unit) { onDispose { flush() } }
    LaunchedEffect(value, focused) {
        if (!focused && unsaved == null && field.text != value) field = TextFieldValue(value, TextRange(value.length))
    }
    WideSettingRow(name, modifier, help) {
        BentoField(field, { typed ->
            val text = typed.text.take(maxLength)
            val changed = text != field.text
            field = if (text == typed.text) typed else typed.copy(text = text, selection = TextRange(text.length))
            if (changed) unsaved = text
        }, name, Modifier.fillMaxWidth().onFocusChanged {
            if (focused && !it.isFocused) flush()
            focused = it.isFocused
        }, placeholder = placeholder)
    }
}
