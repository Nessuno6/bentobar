package com.meridian11.books.bentobar.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ai.NanoAvailability
import com.meridian11.books.bentobar.ai.NanoClient
import com.meridian11.books.bentobar.ai.NanoDownloadEvent
import com.meridian11.books.bentobar.ai.NanoErrorReason
import com.meridian11.books.bentobar.ai.NanoQueryOutcome
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.NanoCatalogEntry
import com.meridian11.books.bentobar.data.NanoItemSpec
import com.meridian11.books.bentobar.data.NanoResult
import com.meridian11.books.bentobar.data.NanoRules
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.data.homeArea
import com.meridian11.books.bentobar.items.ItemType
import com.meridian11.books.bentobar.items.Items
import com.meridian11.books.bentobar.items.NanoItem
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Natural-language search page reached from the One UI Finder icon in the bottom pill.
 * Combines instant local keyword filtering with on-device Gemini Nano semantic matching.
 */
@Composable
internal fun SearchPage() {
    NanoAssistantScreen(buildMode = false)
}

/**
 * Full Gemini Nano page reached from the Galaxy AI icon in the bottom pill.
 * Runs on-device natural-language search and configured bar item creation inside the foreground app.
 */
@Composable
internal fun NanoPage(handoff: Pair<String, Int>? = null, onConsumed: () -> Unit = {}) {
    NanoAssistantScreen(buildMode = true, handoff = handoff, onConsumed = onConsumed)
}

@Composable
private fun NanoAssistantScreen(
    buildMode: Boolean,
    handoff: Pair<String, Int>? = null,
    onConsumed: () -> Unit = {},
) {
    val c = Bento.colors
    val res = LocalResources.current
    val layout = LocalWindowLayout.current
    val cfg by Store.config.collectAsState()
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }

    val nano = NanoClient.shared
    var availability by remember { mutableStateOf(NanoAvailability.CHECKING) }
    LaunchedEffect(nano) { availability = nano.checkAvailability() }

    val shelves = remember(cfg, res) {
        shelvesOf(cfg, { res.getString(it.titleRes) }, { res.getString(it.blurbRes) })
            .filter { it.type.type != NanoItem.type }
    }
    val catalog = remember(shelves) {
        shelves.map { NanoCatalogEntry(it.type.type, it.name, it.blurb, it.type.canBeActive, it.type.iconOnly) }
    }

    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var downloadMb by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<NanoResult?>(null) }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var addedNote by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    val quickMatches = remember(shelves, catalog, query) {
        if (query.isBlank()) shelves
        else {
            val ids = NanoRules.quickMatchTypes(query, catalog, limit = 12)
            ids.mapNotNull { id -> shelves.firstOrNull { it.type.type == id } }
        }
    }

    fun runQuery(text: String = query) {
        val q = text.trim()
        if (q.isEmpty() || availability != NanoAvailability.AVAILABLE) return
        activeJob?.cancel()
        busy = true
        errorRes = null
        addedNote = null
        activeJob = scope.launch {
            when (val outcome = nano.ask(q, catalog)) {
                is NanoQueryOutcome.Ok -> {
                    result = outcome.result
                    errorRes = null
                }
                is NanoQueryOutcome.Failed -> {
                    result = null
                    errorRes = when (outcome.reason) {
                        NanoErrorReason.BUSY -> R.string.nano_err_busy
                        NanoErrorReason.QUOTA -> R.string.nano_err_quota
                        NanoErrorReason.UPDATE_REQUIRED -> R.string.nano_err_update
                        else -> R.string.nano_failed
                    }
                }
            }
            busy = false
        }
    }

    // Auto-run a query handed off from the status bar's Galaxy AI overlay once AICore is available in the foreground.
    LaunchedEffect(handoff, availability) {
        val incoming = handoff?.first?.trim().orEmpty()
        if (incoming.isEmpty()) return@LaunchedEffect
        query = incoming
        if (availability == NanoAvailability.AVAILABLE) {
            onConsumed()
            runQuery(incoming)
        }
    }

    fun downloadNano() {
        if (availability != NanoAvailability.DOWNLOADABLE) return
        availability = NanoAvailability.DOWNLOADING
        downloadMb = null
        errorRes = null
        scope.launch {
            nano.download().collect { ev ->
                when (ev) {
                    NanoDownloadEvent.Started -> downloadMb = 0
                    is NanoDownloadEvent.Progress -> downloadMb = ev.downloadedMb
                    NanoDownloadEvent.Completed -> {
                        downloadMb = null
                        availability = NanoAvailability.AVAILABLE
                        if (query.isNotBlank()) runQuery()
                    }
                    is NanoDownloadEvent.Failed -> {
                        downloadMb = null
                        availability = NanoAvailability.DOWNLOADABLE
                        errorRes = R.string.nano_failed
                    }
                }
            }
        }
    }

    fun addFresh(type: ItemType) {
        val before = Store.config.value
        val id = Store.addFresh(type, cfg.homeArea())
        if (Undo.note(before, added = id)) {
            addedNote = res.getString(R.string.nano_menu_added, res.getString(type.titleRes))
        }
    }

    fun addSpec(spec: NanoItemSpec) {
        val before = Store.config.value
        val id = Store.addSpec(spec, cfg.homeArea())
        val type = Items.of(spec.type)
        if (Undo.note(before, added = id) && type != null) {
            addedNote = res.getString(R.string.nano_menu_added, res.getString(type.titleRes))
        }
    }

    fun addSpecs(specs: List<NanoItemSpec>) {
        if (specs.isEmpty()) return
        val before = Store.config.value
        val ids = Store.addSpecs(specs, cfg.homeArea())
        val first = ids.firstOrNull() ?: return
        if (Undo.note(before, added = first)) {
            addedNote = res.getString(R.string.nano_menu_added_many, specs.size)
        }
    }

    val scroll = rememberScrollState()
    val shellPad = LocalShellPadding.current
    val density = LocalDensity.current
    val topPad = if (shellPad.top > 0.dp) shellPad.top + Space.s else Space.l
    val bottomClear = if (shellPad.hasBottomPill) shellPad.bottom + 64.dp else shellPad.bottom
    val showThumbPill by remember(scroll, layout.kind, density) {
        derivedStateOf {
            layout.kind == WindowClass.NARROW && scroll.value > with(density) { 180.dp.toPx() }
        }
    }
    val showGoToTop by remember(scroll, density) {
        derivedStateOf { scroll.value > with(density) { 280.dp.toPx() } }
    }
    val icon = if (buildMode) Sym.AUTO_AWESOME else Sym.SEARCH
    val headingText = stringResource(if (buildMode) R.string.item_nano_title else R.string.nano_page_search)
    val subtitleText = stringResource(if (buildMode) R.string.nano_menu_subtitle else R.string.nano_search_subtitle)
    val fieldHint = stringResource(if (buildMode) R.string.nano_build_hint else R.string.nano_filter_hint)

    val pageBackdrop = rememberOneUiBackdropState()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 760.dp)
                .fillMaxSize()
                .oneUiBackdropSource(pageBackdrop)
                .verticalScroll(scroll)
                .padding(start = layout.marginDp.dp, end = layout.marginDp.dp, top = topPad, bottom = bottomClear)
                .testTag(if (buildMode) "nano-page" else "search-page"),
        ) {
            // Header
            Row(Modifier.fillMaxWidth().padding(horizontal = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                SymIcon(icon, size = 24.sp, color = c.accent)
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text(headingText, Modifier.semantics { heading() }, style = Bento.type.heading, color = c.ink)
                    Text(subtitleText, style = Bento.type.small, color = c.ink2)
                }
            }

            Spacer(Modifier.height(Space.l))

            // Input card (One UI 26dp flat surface)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.large)).background(c.panel).padding(Space.l)) {
                FilterField(
                    text = query,
                    onText = {
                        query = it
                        addedNote = null
                        if (it.isBlank()) {
                            activeJob?.cancel()
                            busy = false
                            result = null
                            errorRes = null
                        }
                    },
                    label = fieldHint,
                    modifier = Modifier.testTag("nano-page-field"),
                    focus = focus,
                    onSubmit = if (availability == NanoAvailability.AVAILABLE) ({ runQuery() }) else null,
                )

                Spacer(Modifier.height(Space.m))

                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    when (availability) {
                        NanoAvailability.AVAILABLE -> {
                            BentoButton(
                                text = stringResource(if (busy) R.string.nano_asking else R.string.nano_ask),
                                onClick = { runQuery() },
                                modifier = Modifier.testTag("nano-page-ask"),
                                kind = ButtonKind.FILLED,
                                icon = icon,
                                enabled = !busy && query.isNotBlank(),
                            )
                            if (busy) {
                                OneUiWaiting(
                                    size = 28.dp,
                                    description = stringResource(R.string.nano_asking),
                                )
                            }
                        }
                        NanoAvailability.DOWNLOADABLE -> {
                            BentoButton(
                                text = stringResource(R.string.nano_download),
                                onClick = ::downloadNano,
                                kind = ButtonKind.FILLED,
                                icon = Sym.DOWNLOADING,
                            )
                        }
                        NanoAvailability.DOWNLOADING -> {
                            OneUiWaiting(size = 24.dp, description = stringResource(R.string.nano_downloading))
                            Text(
                                downloadMb?.let { stringResource(R.string.nano_downloading_progress, it) }
                                    ?: stringResource(R.string.nano_downloading),
                                style = Bento.type.small,
                                color = c.ink2,
                            )
                        }
                        NanoAvailability.CHECKING -> {
                            OneUiWaiting(size = 22.dp)
                        }
                        NanoAvailability.UNAVAILABLE -> {
                            Text(stringResource(R.string.nano_menu_unavailable), style = Bento.type.help, color = c.ink3)
                        }
                    }
                }

                if (buildMode) {
                    Spacer(Modifier.height(Space.m))
                    val chips = listOf(
                        stringResource(R.string.nano_chip_christmas),
                        stringResource(R.string.nano_chip_tokyo),
                        stringResource(R.string.nano_chip_awake),
                    )
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        chips.forEach { sample ->
                            val interaction = remember { MutableInteractionSource() }
                            Box(
                                Modifier
                                    .recoil(interaction, 0.96f)
                                    .clip(CircleShape)
                                    .background(c.sunk, CircleShape)
                                    .clickable(interaction, indication = null, role = Role.Button) {
                                        query = sample
                                        if (availability == NanoAvailability.AVAILABLE) runQuery(sample)
                                    }
                                    .padding(horizontal = Space.m, vertical = Space.s),
                            ) {
                                Text(sample, style = Bento.type.help.copy(fontWeight = FontWeight.Medium), color = c.ink2, maxLines = 1)
                            }
                        }
                    }
                }

                if (errorRes != null) {
                    Spacer(Modifier.height(Space.s))
                    Text(stringResource(errorRes!!), style = Bento.type.help, color = c.ink3)
                } else if (result?.isEmpty == true && !busy) {
                    Spacer(Modifier.height(Space.s))
                    Text(stringResource(R.string.nano_no_match), style = Bento.type.help, color = c.ink3)
                }

                addedNote?.let { note ->
                    Spacer(Modifier.height(Space.s))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        SymIcon(Sym.CHECK, size = 16.sp, color = c.accent)
                        Text(note, Modifier.weight(1f), style = Bento.type.small.copy(fontWeight = FontWeight.SemiBold), color = c.ink)
                        BentoButton(stringResource(R.string.bar_undo), {
                            if (Undo.undo()) addedNote = null
                        }, kind = ButtonKind.TEXT)
                    }
                }
            }

            // 2a: Ready-to-add configured items card
            val specs = result?.create.orEmpty()
            if (specs.isNotEmpty() && (buildMode || specs.isNotEmpty())) {
                Spacer(Modifier.height(Space.m))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.large))
                        .background(c.panel)
                        .padding(Space.l)
                        .testTag("nano-page-create"),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SymIcon(Sym.AUTO_AWESOME, size = 18.sp, color = c.accent)
                            Spacer(Modifier.width(Space.s))
                            Text(stringResource(R.string.nano_create_heading), style = Bento.type.title, color = c.ink)
                        }
                        if (specs.size > 1) {
                            BentoButton(stringResource(R.string.nano_create_add_all, specs.size), { addSpecs(specs) }, kind = ButtonKind.FILLED)
                        }
                    }
                    Spacer(Modifier.height(Space.m))
                    specs.forEachIndexed { idx, spec ->
                        val type = Items.of(spec.type) ?: return@forEachIndexed
                        val chips = remember(spec, res) { spec.detailChips { res.getString(areaRes(it)) } }
                        if (idx > 0) Hairline()
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                            SymIcon(type.icon, size = 20.sp, color = c.ink2)
                            Spacer(Modifier.width(Space.m))
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(type.titleRes), style = Bento.type.label, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (chips.isNotEmpty()) {
                                    Text(chips.joinToString(" · "), style = Bento.type.help, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            Spacer(Modifier.width(Space.s))
                            BentoButton(
                                stringResource(R.string.nano_create_add),
                                { addSpec(spec) },
                                kind = if (specs.size == 1) ButtonKind.FILLED else ButtonKind.TONAL,
                            )
                        }
                    }
                }
            }

            // 1: Matched items card (Gemini Nano semantic matches first, else live keyword matches)
            val nanoMatched = remember(shelves, result) {
                result?.matches.orEmpty().mapNotNull { id -> shelves.firstOrNull { it.type.type == id } }
            }
            val listShelves = if (nanoMatched.isNotEmpty()) nanoMatched else if (query.isNotBlank() || !buildMode) quickMatches else emptyList()
            if (listShelves.isNotEmpty()) {
                Spacer(Modifier.height(Space.m))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Radius.large))
                        .background(c.panel)
                        .padding(Space.l)
                        .testTag("nano-page-matches"),
                ) {
                    if (nanoMatched.isNotEmpty()) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = Space.s)) {
                            SymIcon(Sym.AUTO_AWESOME, size = 16.sp, color = c.accent)
                            Spacer(Modifier.width(Space.xs))
                            Text(stringResource(R.string.nano_matches_heading), style = Bento.type.strong, color = c.accent)
                        }
                    }
                    listShelves.forEachIndexed { idx, shelf ->
                        if (idx > 0) Hairline()
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                            SymIcon(shelf.type.icon, size = 20.sp, color = c.ink2)
                            Spacer(Modifier.width(Space.m))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(shelf.name, Modifier.weight(1f, fill = false), style = Bento.type.label, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (shelf.inBar) {
                                        Text(stringResource(R.string.library_in_bar), Modifier.padding(start = Space.s), style = Bento.type.help, color = c.ink3)
                                    }
                                }
                                Text(shelf.blurb, style = Bento.type.help, color = c.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(Space.s))
                            BentoIconButton(
                                icon = Sym.ADD,
                                description = stringResource(R.string.library_add, shelf.name),
                                onClick = { addFresh(shelf.type) },
                            )
                        }
                    }
                }
            }
        }

        // One UI 9 thumb-zone floating glass search/ask capsule + Go-to-top on compact screens when scrolled.
        androidx.compose.runtime.CompositionLocalProvider(LocalOneUiBackdrop provides pageBackdrop) {
            if (layout.kind == WindowClass.NARROW) {
                AnimatedVisibility(
                    visible = showThumbPill,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = shellPad.bottom, start = layout.marginDp.dp, end = layout.marginDp.dp),
                    enter = fadeIn(Motion.spec(tween(Motion.GO_TO_TOP, easing = Motion.easing))) +
                        scaleIn(Motion.spec(tween(Motion.GO_TO_TOP, easing = Motion.easing)), initialScale = 0.92f),
                    exit = fadeOut(Motion.spec(tween(Motion.SHORT, easing = Motion.easing))) +
                        scaleOut(Motion.spec(tween(Motion.SHORT, easing = Motion.easing)), targetScale = 0.92f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.s),
                    ) {
                        val pillInteraction = remember { MutableInteractionSource() }
                        Row(
                            Modifier
                                .weight(1f, fill = false)
                                .widthIn(min = 200.dp, max = 300.dp)
                                .height(46.dp)
                                .recoil(pillInteraction, 0.96f)
                                .oneUiGlass(CircleShape)
                                .clickable(pillInteraction, indication = null, role = Role.Button) {
                                    scope.launch {
                                        scroll.animateScrollTo(0)
                                        runCatching { focus.requestFocus() }
                                    }
                                }
                                .padding(horizontal = Space.l)
                                .testTag("nano-thumb-search"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SymIcon(icon, size = 18.sp, color = c.ink2)
                            Spacer(Modifier.width(Space.s))
                            Text(
                                query.ifBlank { fieldHint },
                                style = Bento.type.body,
                                color = if (query.isBlank()) c.ink3 else c.ink,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        OneUiGoToTop(
                            visible = showGoToTop,
                            description = stringResource(R.string.go_to_top),
                            onClick = { scope.launch { scroll.animateScrollTo(0) } },
                        )
                    }
                }
            } else {
                OneUiGoToTop(
                    visible = showGoToTop,
                    description = stringResource(R.string.go_to_top),
                    onClick = { scope.launch { scroll.animateScrollTo(0) } },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 20.dp),
                )
            }
        }
    }
}
