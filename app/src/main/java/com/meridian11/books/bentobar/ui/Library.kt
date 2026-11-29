package com.meridian11.books.bentobar.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ai.NanoAvailability
import com.meridian11.books.bentobar.ai.NanoClient
import com.meridian11.books.bentobar.ai.NanoDownloadEvent
import com.meridian11.books.bentobar.ai.NanoQueryOutcome
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.HiddenMode
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.NanoCatalogEntry
import com.meridian11.books.bentobar.data.NanoItemSpec
import com.meridian11.books.bentobar.data.NanoResult
import com.meridian11.books.bentobar.data.Part
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.fresh
import com.meridian11.books.bentobar.data.homeArea
import com.meridian11.books.bentobar.data.partOf
import com.meridian11.books.bentobar.items.ItemGroup
import com.meridian11.books.bentobar.items.ItemType
import com.meridian11.books.bentobar.items.Items
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** A type in the library; [inBar] while the bar has an item of it. */
data class Shelf(val type: ItemType, val name: String, val blurb: String, val inBar: Boolean)

/** The library's list for [cfg]: every type, group by group. An item of a type this version doesn't know has no row here. */
fun shelvesOf(cfg: BarConfig, name: (ItemType) -> String, blurb: (ItemType) -> String): List<Shelf> =
    ItemGroup.entries.flatMap { Items.inGroup(it) }.map { type ->
        Shelf(type, name(type), blurb(type), inBar = cfg.items.any { it.type == type.type })
    }

/** What the filter leaves: the types whose name or description has [query] in it. No query leaves everything. */
fun List<Shelf>.matching(query: String): List<Shelf> {
    val q = query.trim()
    if (q.isEmpty()) return this
    return filter { it.name.contains(q, ignoreCase = true) || it.blurb.contains(q, ignoreCase = true) }
}

/** Something in the library to bring into view, and to give the keyboard focus if what was pressed had it. */
internal data class Seek(val key: String, val focus: Boolean, val serial: Int) {
    companion object {
        fun type(type: String) = "type:$type"
    }
}

/**
 * The row and the button a [Seek] for [key] goes to. Asked once, after the list has settled, then forgotten; the scroll
 * it started goes on in the row's own scope, so forgetting doesn't stop it halfway.
 */
@Composable
private fun sought(key: String, edit: BarEdit): Pair<BringIntoViewRequester, FocusRequester> {
    val bring = remember { BringIntoViewRequester() }
    val focus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    val seek = edit.seek
    LaunchedEffect(seek) {
        if (seek?.key != key) return@LaunchedEffect
        withFrameNanos { }
        if (seek.focus) runCatching { focus.requestFocus() }
        scope.launch { runCatching { bring.bringIntoView() } }
        if (edit.seek == seek) edit.seek = null
    }
    return bring to focus
}

/**
 * The library, the panel's "Add items": the filter, and every type in its group with a +. What a + did is said on the
 * type's row, with Undo. With several [lanes] on screen "Add to" stands under the filter, set to the area in use or the
 * one just opened, and every + says where it adds. Every change is one of [edit]'s commands. A type's row can be
 * carried into the bar ([reorder]: it registers where it stands; the one carried is dimmed meanwhile). The library
 * takes no drop: a row of the bar is removed on the trash under the list.
 */
@Composable
internal fun Library(cfg: BarConfig, edit: BarEdit, lanes: Lanes, reorder: Reorder, modifier: Modifier = Modifier, selected: Boolean = false) {
    val c = Bento.colors
    val res = LocalResources.current
    val kept by Undo.last.collectAsState()
    val over by Undo.over.collectAsState()
    // What the + just added, while its note stands.
    val added = Undo.added(Undo.noted(kept, over), cfg)
    val shelves = remember(cfg, res) { shelvesOf(cfg, { res.getString(it.titleRes) }, { res.getString(it.blurbRes) }) }
    val catalog = remember(shelves) {
        shelves.map { NanoCatalogEntry(it.type.type, it.name, it.blurb, it.type.canBeActive, it.type.iconOnly) }
    }
    val query = edit.filter
    val shown = remember(shelves, query) { shelves.matching(query) }
    val scroll = rememberScrollState()
    val field = remember { FocusRequester() }
    val scope = rememberCoroutineScope()

    // On-device Gemini Nano (AICore): toggled in the panel to ask to build items.
    val nano = remember { NanoClient() }
    DisposableEffect(nano) { onDispose { nano.close() } }
    var nanoStatus by remember { mutableStateOf(NanoAvailability.CHECKING) }
    LaunchedEffect(nano) { nanoStatus = nano.checkAvailability() }
    var nanoBuildOn by remember { mutableStateOf(false) }
    var nanoBusy by remember { mutableStateOf(false) }
    var nanoDownloadMb by remember { mutableStateOf<Int?>(null) }
    var nanoResult by remember { mutableStateOf<NanoResult?>(null) }
    var nanoForQuery by remember { mutableStateOf("") }
    var nanoError by remember { mutableStateOf(false) }
    var nanoJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(query, nanoBuildOn) {
        scroll.scrollTo(0)
        if (!nanoBuildOn || query != nanoForQuery) {
            nanoJob?.cancel()
            nanoBusy = false
            nanoResult = null
            nanoError = false
        }
    }

    fun askNano() {
        val q = query.trim()
        if (q.isEmpty() || !nanoBuildOn || nanoStatus != NanoAvailability.AVAILABLE) return
        nanoJob?.cancel()
        nanoBusy = true
        nanoError = false
        nanoForQuery = query
        nanoJob = scope.launch {
            when (val outcome = nano.ask(q, catalog)) {
                is NanoQueryOutcome.Ok -> {
                    nanoResult = outcome.result
                    nanoError = false
                }
                is NanoQueryOutcome.Failed -> {
                    nanoResult = null
                    nanoError = true
                }
            }
            nanoBusy = false
        }
    }

    fun downloadNano() {
        if (nanoStatus != NanoAvailability.DOWNLOADABLE) return
        nanoStatus = NanoAvailability.DOWNLOADING
        nanoDownloadMb = null
        nanoError = false
        scope.launch {
            nano.download().collect { ev ->
                when (ev) {
                    NanoDownloadEvent.Started -> nanoDownloadMb = 0
                    is NanoDownloadEvent.Progress -> nanoDownloadMb = ev.downloadedMb
                    NanoDownloadEvent.Completed -> {
                        nanoDownloadMb = null
                        nanoStatus = NanoAvailability.AVAILABLE
                        if (nanoBuildOn && query.isNotBlank()) askNano()
                    }
                    is NanoDownloadEvent.Failed -> {
                        nanoDownloadMb = null
                        nanoStatus = NanoAvailability.DOWNLOADABLE
                        nanoError = true
                    }
                }
            }
        }
    }

    LaunchedEffect(edit.focusFilter) {
        if (!edit.focusFilter) return@LaunchedEffect
        withFrameNanos { }
        runCatching { field.requestFocus() }
        edit.focusFilter = false
    }
    // Where a + adds, said only while there is a choice.
    val to = if (lanes.several) edit.addTo ?: cfg.homeArea() else null
    val toName = to?.let { stringResource(areaRes(it)) }
    // Something to go to that the filter hides, or that has no row here: nothing goes there later, out of the blue.
    LaunchedEffect(edit.seek) {
        val seek = edit.seek ?: return@LaunchedEffect
        repeat(3) { withFrameNanos { } }
        if (edit.seek == seek) edit.seek = null
    }
    val filterLabel = stringResource(if (nanoBuildOn) R.string.nano_build_hint else R.string.library_filter)
    val nanoMatchedShelves = remember(shelves, nanoResult) {
        val ids = nanoResult?.matches.orEmpty()
        if (ids.isEmpty()) emptyList() else ids.mapNotNull { id -> shelves.firstOrNull { it.type.type == id } }
    }
    val nanoMatchedIds = remember(nanoMatchedShelves) { nanoMatchedShelves.mapTo(HashSet()) { it.type.type } }

    Column(modifier.fillMaxSize().padding(start = Space.l, top = 14.dp, end = 6.dp).testTag("library")) {
        FilterField(edit.filter, { edit.filter = it }, filterLabel, Modifier.padding(end = 10.dp).testTag("filter"), field,
            find = BarKeys.FIND.caps(res), clear = BarKeys.ESC.caps(res), held = reorder.busy, ends = selected,
            onSubmit = if (nanoBuildOn && nanoStatus == NanoAvailability.AVAILABLE) ::askNano else null)
        if (nanoStatus != NanoAvailability.UNAVAILABLE && nanoStatus != NanoAvailability.CHECKING) {
            val toggleInteraction = remember { MutableInteractionSource() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = Space.s, end = 10.dp)
                    .heightIn(min = Target.control)
                    .states(toggleInteraction, radius = Radius.medium)
                    .toggleable(nanoBuildOn, toggleInteraction, indication = null, role = Role.Switch) { on ->
                        nanoBuildOn = on
                        if (on && nanoStatus == NanoAvailability.DOWNLOADABLE) downloadNano()
                    }
                    .padding(horizontal = Space.xs)
                    .testTag("nano-toggle"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SymIcon(Sym.AUTO_AWESOME, size = 16.sp, color = if (nanoBuildOn) c.accent else c.ink2)
                Spacer(Modifier.width(Space.s))
                Text(stringResource(R.string.nano_toggle_build), Modifier.weight(1f), style = Bento.type.small.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                SwitchMark(nanoBuildOn)
            }
        }
        if (nanoBuildOn && nanoStatus == NanoAvailability.AVAILABLE && (query.isNotBlank() || nanoBusy)) {
            Row(
                Modifier.fillMaxWidth().padding(top = Space.xs, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s),
            ) {
                BentoButton(
                    text = stringResource(if (nanoBusy) R.string.nano_asking else R.string.nano_ask),
                    onClick = ::askNano,
                    modifier = Modifier.testTag("nano-ask"),
                    kind = ButtonKind.FILLED,
                    icon = Sym.AUTO_AWESOME,
                    enabled = !nanoBusy && query.isNotBlank(),
                )
                if (nanoBusy) OneUiWaiting(size = 24.dp, description = stringResource(R.string.nano_asking))
            }
        } else if (nanoBuildOn && nanoStatus == NanoAvailability.DOWNLOADING) {
            Row(Modifier.fillMaxWidth().padding(top = Space.xs, end = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                OneUiWaiting(size = 20.dp, description = stringResource(R.string.nano_downloading))
                Text(
                    text = nanoDownloadMb?.let { stringResource(R.string.nano_downloading_progress, it) } ?: stringResource(R.string.nano_downloading),
                    modifier = Modifier.testTag("nano-downloading"),
                    style = Bento.type.help,
                    color = c.ink2,
                )
            }
        }
        if (nanoError) {
            Text(stringResource(R.string.nano_failed), Modifier.padding(start = Space.xs, top = Space.s, end = 10.dp).testTag("nano-error"),
                style = Bento.type.help, color = c.ink3)
        } else if (nanoResult?.isEmpty == true) {
            Text(stringResource(R.string.nano_no_match), Modifier.padding(start = Space.xs, top = Space.s, end = 10.dp).testTag("nano-empty"),
                style = Bento.type.help, color = c.ink3)
        }
        if (query.isNotBlank()) Text(pluralStringResource(R.plurals.add_filter_count, shown.size, shown.size, shelves.size),
            Modifier.padding(start = Space.xs, top = 10.dp, end = Space.xs).semantics { liveRegion = LiveRegionMode.Polite }.testTag("filter-count"),
            style = Bento.type.help, color = c.ink3)
        if (to != null) Row(Modifier.fillMaxWidth().padding(top = 10.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val label = stringResource(R.string.areas_add_to)
            val areas = areaChoices()
            Text(label, Modifier.padding(start = Space.xs), style = Bento.type.small, color = c.ink2, maxLines = lines())
            Spacer(Modifier.width(Space.m))
            Segment(areas.map { SegmentPart(it.second, spoken = "$label ${it.second}") }, areas.indexOfFirst { it.first == to }, { edit.addTo = areas[it].first },
                Modifier.weight(1f).testTag("add-to"), sides = true)
        }
        // That row is pinned and has its edge: the list scrolls under a line.
        if (to != null) Box(Modifier.padding(top = 10.dp, end = 10.dp).fillMaxWidth().height(1.dp).background(c.line).testTag("library-edge"))
        Column(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { reorder.libraryView = it }.scrollThumb(scroll, c.thumb).verticalScroll(scroll).padding(end = 10.dp, bottom = Space.m)) {
            val specs = nanoResult?.create.orEmpty()
            if (specs.isNotEmpty()) {
                NanoCreateCard(specs, edit, Modifier.padding(top = Space.m, bottom = Space.s))
            }
            if (nanoMatchedShelves.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(start = Space.xs, top = Space.m, bottom = Space.xs).testTag("group:NANO"), verticalAlignment = Alignment.CenterVertically) {
                    SymIcon(Sym.AUTO_AWESOME, size = 14.sp, color = c.accent)
                    Spacer(Modifier.width(Space.xs))
                    Text(stringResource(R.string.nano_matches_heading), Modifier.semantics { heading() },
                        style = Bento.type.help.copy(fontWeight = FontWeight.SemiBold), color = c.accent)
                }
                nanoMatchedShelves.forEach { shelf ->
                    key("nano:${shelf.type.type}") { TypeRow(shelf, cfg, added?.takeIf { it.type == shelf.type.type }, edit, toName, reorder) }
                }
            }
            ItemGroup.entries.forEach { group ->
                val here = shown.filter { it.type.group == group && it.type.type !in nanoMatchedIds }
                if (here.isEmpty()) return@forEach
                key(group) { GroupHead(group) }
                here.forEach { shelf ->
                    key(shelf.type.type) { TypeRow(shelf, cfg, added?.takeIf { it.type == shelf.type.type }, edit, toName, reorder) }
                }
            }
        }
    }
}

/** One UI rounded card presenting configured bar items proposed by on-device Gemini Nano. */
@Composable
private fun NanoCreateCard(specs: List<NanoItemSpec>, edit: BarEdit, modifier: Modifier = Modifier) {
    val c = Bento.colors
    val res = LocalResources.current
    Column(modifier.fillMaxWidth().background(c.sunk, RoundedCornerShape(Radius.large)).padding(Space.m).testTag("nano-create-card")) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SymIcon(Sym.AUTO_AWESOME, size = 16.sp, color = c.accent)
                Spacer(Modifier.width(Space.s))
                Text(stringResource(R.string.nano_create_heading), style = Bento.type.strong, color = c.ink)
            }
            if (specs.size > 1) {
                BentoButton(stringResource(R.string.nano_create_add_all, specs.size), { edit.addSpecs(specs) },
                    Modifier.testTag("nano-add-all"), kind = ButtonKind.FILLED)
            }
        }
        Spacer(Modifier.height(Space.s))
        specs.forEachIndexed { index, spec ->
            val type = Items.of(spec.type) ?: return@forEachIndexed
            val chips = remember(spec, res) { spec.detailChips { res.getString(areaRes(it)) } }
            if (index > 0) Box(Modifier.fillMaxWidth().padding(vertical = Space.s).height(1.dp).background(c.line))
            Row(Modifier.fillMaxWidth().testTag("nano-spec:${spec.type}"), verticalAlignment = Alignment.CenterVertically) {
                SymIcon(type.icon, size = 18.sp, color = c.ink2)
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(type.titleRes), style = Bento.type.label, color = c.ink, maxLines = lines(), overflow = TextOverflow.Ellipsis)
                    if (chips.isNotEmpty()) {
                        Text(chips.joinToString(" · "), style = Bento.type.help, color = c.ink2, maxLines = lines(2), overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.width(Space.s))
                BentoButton(stringResource(R.string.nano_create_add), { edit.addSpec(spec) },
                    Modifier.testTag("nano-add:${spec.type}"), kind = if (specs.size == 1) ButtonKind.FILLED else ButtonKind.TONAL)
            }
        }
    }
}

/** A row of the library while it is carried into the bar: still in its place, dimmed. */
private const val CARRIED_ALPHA = 0.4f

@Composable
private fun GroupHead(group: ItemGroup) {
    val c = Bento.colors
    Column(Modifier.fillMaxWidth().padding(start = Space.xs, top = Space.m, bottom = Space.xs).testTag("group:${group.name}")) {
        Text(stringResource(group.title), Modifier.semantics { heading() }, style = Bento.type.help.copy(fontWeight = FontWeight.SemiBold), color = c.ink3)
        group.caption?.let { Text(stringResource(it), style = Bento.type.help, color = c.ink3) }
    }
}

/**
 * A type: glyph, name ("In your bar" after it), what it is, and for a type that comes waiting on its rule where its +
 * puts it. Right after a + it says "Added" in the description's place, with Undo, for a note's time ([NoteTime]:
 * the pointer over those words or the keyboard in that Undo holds it; the + itself, where both are after the press,
 * does not). Its + always adds a fresh item.
 * [to] is the area's name while "Add to" is on screen: the + and both lines then say it.
 */
@Composable
private fun TypeRow(shelf: Shelf, cfg: BarConfig, added: ItemConfig?, edit: BarEdit, to: String?, reorder: Reorder) {
    val c = Bento.colors
    val type = shelf.type
    val (bring, plus) = sought(Seek.type(type.type), edit)
    val source = From.TYPE to type.type
    val carried = reorder.carried?.let { it.from == From.TYPE && it.type == type.type } == true
    val hold = remember { NoteHold() }
    if (added != null) NoteTime(hold)
    Row(Modifier.bringIntoViewRequester(bring).testTag("type:${type.type}").fillMaxWidth().heightIn(min = TYPE_ROW)
        .onGloballyPositioned { reorder.sources[source] = it }.alpha(if (carried) CARRIED_ALPHA else 1f)
        .padding(start = Space.xs, top = Space.xs, bottom = Space.xs), verticalAlignment = Alignment.CenterVertically) {
        SymIcon(type.icon, size = 18.sp, color = c.ink2)
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f).padding(vertical = TYPE_AIR)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(shelf.name, Modifier.weight(1f, fill = false), style = Bento.type.label, color = c.ink, maxLines = lines(), overflow = TextOverflow.Ellipsis)
                if (shelf.inBar) Text(stringResource(R.string.library_in_bar), Modifier.padding(start = Space.s), style = Bento.type.help, color = c.ink3, maxLines = lines())
            }
            if (added != null) {
                val rule = if (added.whenActive && cfg.partOf(added) == Part.LOWER) type.trigger?.short(added) ?: stringResource(R.string.row_when_active) else null
                Row(Modifier.holdsNote(hold).testTag("added"), verticalAlignment = Alignment.CenterVertically) {
                    SymIcon(Sym.CHECK, size = 14.sp, color = c.accent)
                    Spacer(Modifier.width(Space.xs))
                    val at = if (to != null) stringResource(areaRes(added.area)) else null
                    Text(when {
                        at != null && rule != null -> stringResource(R.string.add_added_to_rule, at, rule)
                        at != null -> stringResource(R.string.add_added_to, at)
                        rule != null -> stringResource(R.string.add_added_rule, rule)
                        else -> stringResource(R.string.add_added)
                    },
                        style = Bento.type.help.copy(fontWeight = FontWeight.SemiBold), color = c.ink, maxLines = lines(2), overflow = TextOverflow.Ellipsis)
                }
            } else {
                Text(shelf.blurb, style = Bento.type.help, color = c.ink3)
                if (type.addsWhenActive) {
                    val rule = remember(type) { type.trigger?.short(type.fresh("", Position.RIGHT)) } ?: stringResource(R.string.row_when_active)
                    val chevron = cfg.hiddenMode != HiddenMode.SHOW_ALL
                    val words = if (to != null) stringResource(R.string.library_adds_to, to, rule)
                        else stringResource(if (chevron) R.string.library_adds_behind else R.string.library_adds_when_active, rule)
                    Text(words, Modifier.said(arrowInWords(words)).testTag("adds"),
                        style = Bento.type.help.copy(fontWeight = FontWeight.Medium), color = c.ink2)
                }
            }
        }
        Spacer(Modifier.width(Space.m).onGloballyPositioned { reorder.stops[source] = it })
        if (added != null) {
            LibraryUndo(edit, hold)
            Spacer(Modifier.width(2.dp))
        }
        BentoIconButton(Sym.ADD, if (to != null) stringResource(R.string.library_add_to, shelf.name, to) else stringResource(R.string.library_add, shelf.name),
            { edit.add(type) }, Modifier.focusRequester(plus).testTag("add:${type.type}"))
    }
}

/** The one Undo, where the library says what it just did. */
@Composable
private fun LibraryUndo(edit: BarEdit, hold: NoteHold) {
    var focused by remember { mutableStateOf(false) }
    BentoButton(stringResource(R.string.bar_undo), { edit.undo(focused) },
        Modifier.deafAtFirst().holdsNote(hold).onFocusChanged { focused = it.isFocused }.testTag("library-undo"), kind = ButtonKind.TEXT)
}

/** A type's row at its lowest: a name and one line of help. */
private val TYPE_ROW = 64.dp
/**
 * The room above and below a type's words, inside the row's own padding. It is what a name and one line of help have
 * in a row of [TYPE_ROW]; a row that says more grows by its lines and keeps it, so the list keeps its rhythm.
 */
private val TYPE_AIR = 13.dp
