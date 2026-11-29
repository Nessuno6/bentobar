package com.meridian11.books.bentobar.items

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.meridian11.books.bentobar.R
import com.meridian11.books.bentobar.ai.NanoAvailability
import com.meridian11.books.bentobar.ai.NanoClient
import com.meridian11.books.bentobar.ai.NanoDownloadEvent
import com.meridian11.books.bentobar.ai.NanoErrorReason
import com.meridian11.books.bentobar.ai.NanoQueryOutcome
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.NanoCatalogEntry
import com.meridian11.books.bentobar.data.NanoResult
import com.meridian11.books.bentobar.data.NanoRules
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.ui.MainActivity
import com.meridian11.books.bentobar.ui.MenuCard
import com.meridian11.books.bentobar.ui.MenuDivider
import com.meridian11.books.bentobar.ui.MenuEntry
import com.meridian11.books.bentobar.ui.MenuNote
import com.meridian11.books.bentobar.ui.Radius
import com.meridian11.books.bentobar.ui.SectionLabel
import com.meridian11.books.bentobar.ui.SmallIconButton
import com.meridian11.books.bentobar.util.Sym
import com.meridian11.books.bentobar.util.SymIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Gemini Nano: a status bar element with the Galaxy AI icon. Clicking it opens a popup for
 * on-device natural-language search and creating configured bar items via Android AICore.
 */
object NanoItem : ItemType("nano", R.string.item_nano_title, Sym.AUTO_AWESOME, R.string.item_nano_desc) {
    override val group = ItemGroup.TOOLS
    override val iconOnly = true
    override val menuWidthDp = 360
    override val refreshMs = 60_000L

    override fun state(item: ItemConfig) = ItemState(
        icon = Sym.AUTO_AWESOME,
        desc = Env.str(R.string.item_nano_title),
    )

    override val menu: @Composable (ItemConfig, MenuHost) -> Unit = { item, host -> NanoMenu(item, host) }
}

private fun areaNameRes(area: Position): Int = when (area) {
    Position.LEFT -> R.string.areas_left
    Position.CENTER -> R.string.areas_middle
    Position.RIGHT -> R.string.areas_right
}

@Composable
private fun NanoMenu(item: ItemConfig, host: MenuHost) {
    val res = LocalResources.current
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val nano = NanoClient.shared

    val catalog = remember(res) {
        Items.all
            .filter { it.type != NanoItem.type }
            .map {
                NanoCatalogEntry(
                    type = it.type,
                    name = res.getString(it.titleRes),
                    blurb = res.getString(it.blurbRes),
                    canBeActive = it.canBeActive,
                    iconOnly = it.iconOnly,
                )
            }
    }

    var availability by remember { mutableStateOf(NanoAvailability.CHECKING) }
    LaunchedEffect(nano) { availability = nano.checkAvailability() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

    var query by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var downloadMb by remember { mutableStateOf<Int?>(null) }
    var result by remember { mutableStateOf<NanoResult?>(null) }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var addedNote by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<Job?>(null) }

    // Fast deterministic multi-word keyword matches as the user types.
    val quickMatches = remember(query, catalog) {
        NanoRules.quickMatchTypes(query, catalog).mapNotNull { Items.of(it) }
    }

    fun askNano() {
        val q = query.trim()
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
                    if (outcome.reason == NanoErrorReason.BACKGROUND_BLOCKED) {
                        // Android AICore requires a foreground Activity: hand off cleanly to BentoBar's Nano page.
                        busy = false
                        host.afterClose { MainActivity.openNano(Env.app, q) }
                        host.close()
                        return@launch
                    }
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
                        if (query.isNotBlank()) askNano()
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

    MenuCard(
        Sym.AUTO_AWESOME,
        stringResource(R.string.item_nano_title),
        stringResource(R.string.nano_menu_subtitle),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = {
                    query = it
                    addedNote = null
                    if (it.isBlank()) {
                        activeJob?.cancel()
                        busy = false
                        result = null
                        errorRes = null
                    }
                },
                placeholder = {
                    Text(
                        stringResource(R.string.nano_filter_hint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                singleLine = true,
                shape = CircleShape,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { askNano() }, onDone = { askNano() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .onPreviewKeyEvent { e ->
                        if (e.key == Key.Enter || e.key == Key.NumPadEnter) {
                            if (e.type == KeyEventType.KeyDown) askNano()
                            true
                        } else false
                    },
            )
            if (availability == NanoAvailability.AVAILABLE) {
                SmallIconButton(
                    sym = if (busy) Sym.PENDING else Sym.AUTO_AWESOME,
                    label = stringResource(R.string.nano_ask),
                    onClick = { if (!busy) askNano() },
                )
            }
        }

        if (availability == NanoAvailability.DOWNLOADABLE) {
            Spacer(Modifier.height(8.dp))
            FilledTonalButton(
                onClick = ::downloadNano,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SymIcon(Sym.DOWNLOADING, size = 18.sp)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.nano_download))
            }
        } else if (availability == NanoAvailability.DOWNLOADING) {
            Spacer(Modifier.height(6.dp))
            MenuNote(
                downloadMb?.let { stringResource(R.string.nano_downloading_progress, it) }
                    ?: stringResource(R.string.nano_downloading),
            )
        } else if (availability == NanoAvailability.UNAVAILABLE) {
            Spacer(Modifier.height(6.dp))
            MenuNote(stringResource(R.string.nano_menu_unavailable))
        }

        if (busy) {
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.meridian11.books.bentobar.ui.OneUiWaiting(size = 22.dp, description = stringResource(R.string.nano_asking))
                MenuNote(stringResource(R.string.nano_asking))
            }
        } else if (errorRes != null) {
            Spacer(Modifier.height(6.dp))
            MenuNote(stringResource(errorRes!!))
        } else if (result?.isEmpty == true) {
            Spacer(Modifier.height(6.dp))
            MenuNote(stringResource(R.string.nano_no_match))
        }

        addedNote?.let { note ->
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SymIcon(Sym.CHECK, size = 16.sp, color = MaterialTheme.colorScheme.primary)
                Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
            }
        }

        val specs = result?.create.orEmpty()
        val matchedTypes = remember(result, quickMatches) {
            val fromNano = result?.matches.orEmpty().mapNotNull { Items.of(it) }.filter { it.type != NanoItem.type }
            if (fromNano.isNotEmpty()) fromNano else quickMatches
        }

        if (specs.isNotEmpty() || matchedTypes.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (specs.isNotEmpty()) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f), RoundedCornerShape(Radius.large))
                            .padding(12.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                SymIcon(Sym.AUTO_AWESOME, size = 16.sp, color = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.nano_create_heading),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            if (specs.size > 1) {
                                FilledTonalButton(
                                    onClick = {
                                        Store.addSpecs(specs, item.area)
                                        addedNote = res.getString(R.string.nano_menu_added_many, specs.size)
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text(stringResource(R.string.nano_create_add_all, specs.size), maxLines = 1)
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        specs.forEachIndexed { idx, spec ->
                            val type = Items.of(spec.type) ?: return@forEachIndexed
                            val chips = remember(spec, res) { spec.detailChips { res.getString(areaNameRes(it)) } }
                            if (idx > 0) MenuDivider()
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SymIcon(type.icon, size = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        stringResource(type.titleRes),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (chips.isNotEmpty()) {
                                        Text(
                                            chips.joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                FilledTonalButton(
                                    onClick = {
                                        Store.addSpec(spec, item.area)
                                        addedNote = res.getString(R.string.nano_menu_added, res.getString(type.titleRes))
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                ) {
                                    Text(stringResource(R.string.nano_create_add), maxLines = 1)
                                }
                            }
                        }
                    }
                    if (matchedTypes.isNotEmpty()) Spacer(Modifier.height(8.dp))
                }

                if (matchedTypes.isNotEmpty()) {
                    SectionLabel(stringResource(R.string.nano_matches_heading))
                    matchedTypes.forEach { type ->
                        val title = stringResource(type.titleRes)
                        MenuEntry(type.icon, title, trailing = { SymIcon(Sym.ADD, size = 18.sp) }) {
                            Store.addFresh(type, item.area)
                            addedNote = res.getString(R.string.nano_menu_added, title)
                        }
                    }
                }
            }
        }
    }
}
