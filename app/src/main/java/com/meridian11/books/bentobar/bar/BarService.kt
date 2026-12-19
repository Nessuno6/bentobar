package com.meridian11.books.bentobar.bar

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.view.Display
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.meridian11.books.bentobar.data.HiddenMode
import com.meridian11.books.bentobar.data.areasInUse
import com.meridian11.books.bentobar.data.asRightArea
import com.meridian11.books.bentobar.data.carrierOverflow
import com.meridian11.books.bentobar.data.chevronOpensMenu
import com.meridian11.books.bentobar.data.stripPlan
import com.meridian11.books.bentobar.data.behindChevron
import com.meridian11.books.bentobar.data.homeArea
import com.meridian11.books.bentobar.data.moved
import com.meridian11.books.bentobar.data.owedIds
import com.meridian11.books.bentobar.data.ItemConfig
import com.meridian11.books.bentobar.data.Pill
import com.meridian11.books.bentobar.data.Position
import com.meridian11.books.bentobar.data.BarConfig
import com.meridian11.books.bentobar.data.ROOM_ORDER
import com.meridian11.books.bentobar.data.Screens
import com.meridian11.books.bentobar.data.Section
import com.meridian11.books.bentobar.data.Store
import com.meridian11.books.bentobar.items.Chips
import com.meridian11.books.bentobar.items.DisplaysItem
import com.meridian11.books.bentobar.items.Env
import com.meridian11.books.bentobar.items.Items
import com.meridian11.books.bentobar.items.Settle
import com.meridian11.books.bentobar.items.Ticker
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * BentoBar's accessibility service. It reads SystemUI's status bar window (layout and text colour)
 * and, of other windows, where they are and never what is in them; it draws BentoBar's items in
 * overlay windows on top of the bar, and performs the global actions of the Tools menu when asked.
 * It doesn't observe keys or touches.
 */
class BarService : AccessibilityService() {
    companion object {
        const val TAG = "BentoBar"

        /** The connected service, or null. Only bar/ may hold it; the rest of the app asks [global] or Env.running. */
        @Volatile var current: BarService? = null
            private set

        /** One of the Tools and Shortcut menu's global actions (Back, Home, Recents...), false with no service. */
        fun global(action: Int): Boolean = current?.performGlobalAction(action) ?: false

        /** Closes the popup last opened for another app's item, if it is still open. */
        fun closeSharedItem() {
            current?.controller()?.closeShared()
        }

        /** Opens a shared item's popup at [at] on screen; returns whether the service is up. */
        fun openSharedItem(id: String, at: Rect, hover: Boolean): Boolean {
            val ctrl = current?.controller() ?: return false
            ctrl.openAt(id, at, hover = hover)
            return true
        }
    }

    private var bar: BarController? = null
    /** A strip on each external display's desktop taskbar (DeX), by display id. */
    private val desks = HashMap<Int, BarController>()
    private val displayManager by lazy { getSystemService(android.hardware.display.DisplayManager::class.java) }
    private val displays = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = syncDesks()
        override fun onDisplayRemoved(displayId: Int) = syncDesks()
        override fun onDisplayChanged(displayId: Int) {}
    }

    /**
     * A controller for each external display (a monitor, a wireless one), none for the device's own screen, virtual
     * displays (screen recording) or private ones. One that finds no taskbar there just stays hidden.
     */
    private fun syncDesks() {
        if (bar == null) return
        val wanted = runCatching { displayManager.displays.toList() }.getOrDefault(emptyList()).filter {
            it.displayId != Display.DEFAULT_DISPLAY && it.flags and Display.FLAG_PRESENTATION != 0 && it.flags and Display.FLAG_PRIVATE == 0
        }.map { it.displayId }.toSet()
        (desks.keys - wanted).forEach { id -> desks.remove(id)?.stop(); Log.i(TAG, "desk strip $id stopped") }
        (wanted - desks.keys).forEach { id -> desks[id] = BarController(this, id).also { it.start() }; Log.i(TAG, "desk strip $id started") }
    }

    override fun onServiceConnected() {
        Env.init(this)
        current = this
        bar?.stop() // connected again without an unbind: the old strip's windows mustn't stay up
        bar = BarController(this).also { it.start() }
        runCatching { displayManager.registerDisplayListener(displays, android.os.Handler(mainLooper)) }
        syncDesks()
        Chips.update(this)
        com.meridian11.books.bentobar.ui.Setup.refresh(this)
        com.meridian11.books.bentobar.items.Link.follow(android.os.SystemClock.elapsedRealtime())
        Log.i(TAG, "service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) { bar?.onEvent(event); desks.values.forEach { it.onEvent(event) } }
    override fun onInterrupt() {}

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        bar?.onConfigChanged(newConfig)
        desks.values.forEach { it.onConfigChanged(newConfig) }
    }

    override fun onUnbind(intent: Intent?): Boolean { shutdown(); return super.onUnbind(intent) }
    override fun onDestroy() { shutdown(); super.onDestroy() }

    /**
     * Runs on unbind and again on destroy; a rebind makes a new controller in [onServiceConnected].
     * (UiAutomation, e.g. `uiautomator dump`, unbinds every accessibility service while it runs.)
     */
    private fun shutdown() {
        val stopping = bar
        bar = null // first: whatever stop() does, it runs once per controller
        // While the controller is still there, once for it: what a type holds beyond the bar (a mute, an endless Focus) ends
        // with the service. A rebind ends it too: it can't be told from an ending.
        if (stopping != null) for (t in Items.all) Ticker.guarded(t, "settle") { t.settle(Settle.SERVICE_ENDING) }
        stopping?.stop()
        runCatching { displayManager.unregisterDisplayListener(displays) }
        desks.values.forEach { it.stop() }; desks.clear()
        if (current === this) current = null
        Chips.update(this)
        com.meridian11.books.bentobar.ui.Setup.refresh(this)
    }

    fun controller(): BarController? = bar
    /** The strip on another display's taskbar, if there is one. */
    fun controller(displayId: Int): BarController? = desks[displayId]
}

/**
 * One strip (or one strip per area on the device's own screen) and its popups on one display: the device's own
 * screen ([displayId] the default), in its status bar, or an external display's desktop taskbar along the bottom
 * ([desk]: Samsung DeX, which has no status bar there), where the strip ends right before the system icons and popups
 * open above it.
 */
class BarController(private val service: AccessibilityService, val displayId: Int = Display.DEFAULT_DISPLAY) {
    private val desk = displayId != Display.DEFAULT_DISPLAY
    /** The display's own context: windows made with it go on that display (an accessibility service's keeps its token). */
    private val ctx: Context = if (!desk) service
        else service.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(displayId)?.let { service.createDisplayContext(it) } ?: service
    private val tag = if (desk) "${BarService.TAG}:$displayId" else BarService.TAG
    /** Who keeps the item clock running: one name a strip. */
    private val who = if (desk) "bar$displayId" else "bar"
    /** Items that don't fit this strip: the app's own list for the device's screen, one of its own on another display. */
    private val overflow = if (desk) kotlinx.coroutines.flow.MutableStateFlow<Set<String>>(emptySet()) else BarOverflow.ids
    /** "Show on" lets this display have a strip. */
    private fun wanted(cfg: BarConfig) = cfg.screens == Screens.ALL || (cfg.screens == Screens.OTHER) == desk
    /**
     * The display's size. A display context isn't a window's: its window manager measures the device's own screen,
     * so another display's size is asked of the display itself.
     */
    @Suppress("DEPRECATION")
    private fun screenBounds(): Rect = if (!desk) wm.currentWindowMetrics.bounds
        else ctx.display.let { d -> android.graphics.Point().also { d.getRealSize(it) }.let { Rect(0, 0, it.x, it.y) } }
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val pm = service.getSystemService(PowerManager::class.java)
    private val km = service.getSystemService(KeyguardManager::class.java)
    private val density get() = ctx.resources.displayMetrics.density

    // Read by the strip's composition.
    private val expanded = object {
        private val state = mutableStateOf(false)
        var value: Boolean
            get() = state.value
            set(v) {
                state.value = v; Ticker.revealHidden = v || menus.menuKey == MenuKey.Bar; if (v) Ticker.refresh()
                // Out: a click anywhere else folds them away again (see [outsideClick]).
                watchOutside()
            }
    }
    /** The strip's colours and the readings of the status bar behind them. */
    private val colors = ColorReader(ctx, main, object : ColorReader.Facts {
        override val started get() = this@BarController.started
        override val onScreen get() = strips.any { it.shown }
        // None on view: a strip shown and not measured yet has an invisible window, as one with nothing to draw has.
        // While another app (e.g. Dynamic Notch) claims the whole bar, keep sampling so shared popups follow the status bar.
        override val empty get() = onView.value.isEmpty() && !com.meridian11.books.bentobar.items.Claims.claim.value.whole
        override val interactive get() = pm.isInteractive
        override val snapshot get() = snap
    }, updateLiveLook = !desk, tag = tag) { s, wasLight, done -> StatusBarScan.shoot(service, s, wasLight, done) }
    private val look get() = colors.look
    /** The room the first strip has: none (0) is what the status calls no room. Each strip's own room is its [AreaStrip.maxWidth]. */
    private val firstBudget = mutableIntStateOf(0)
    private val heightDp = mutableStateOf(36.dp)

    /** A strip for each area, in room order. On screen are those of the areas in use that have room. */
    private val strips = ROOM_ORDER.map { area ->
        val title = when (area) {
            Position.RIGHT -> if (desk) "BentoBar $displayId" else "BentoBar"
            Position.LEFT -> if (desk) "BentoBar $displayId left" else "BentoBar left"
            Position.CENTER -> if (desk) "BentoBar $displayId middle" else "BentoBar middle"
        }
        AreaStrip(area, Overlay(ctx, title, onOutside = { outsideClick(it) }).apply { params.width = 1; watchOutside(false) })
    }
    /** The area whose strip does what the bar does once: the first one placed. State: a strip that becomes it is composed again. */
    private var carrier by mutableStateOf(ROOM_ORDER.first())
    private fun carrierStrip() = strips.first { it.area == carrier }
    /** The areas in use that have no room right now: their items are on no strip. */
    private val owed = mutableStateOf(emptySet<Position>())
    /** What those areas would draw now, as the first strip last said it: its ‹ is for them, and its menu lists them. */
    private var owedItems = emptySet<String>()
    /**
     * The areas whose strip is on view: on screen, measured and with something to draw. Not [AreaStrip.draws], which also
     * counts a strip that has not been measured yet. The empty capsule is the home area's only while no other is among them.
     */
    private val onView = mutableStateOf(emptySet<Position>())
    /** The areas placed, in room order: the strips whose window may keep the screen on ([KeepAwakeRule.holder]). */
    private var placedAreas: List<Position> = emptyList()

    /** The strip's window that keeps the screen on now: the first placed that is visible. Null when none is. */
    private fun awakeWindow(): Overlay? =
        KeepAwakeRule.holder(placedAreas, strips.associate { it.area to it.state() })?.let { area -> strips.first { it.area == area }.window }

    /** Keep awake: a flag on the visible strip's window, a wake lock while no strip is visible to carry it. */
    private val awake = KeepAwake(main, pm, km, scope, strips.map { it.window }, enabled = !desk) { awakeWindow() }

    /**
     * Presses outside the bar are heard by one strip's window alone (the first on view: [PopupRules.watchingArea]), and
     * only while hidden items are out: one press is heard once, in however many windows the bar is. Asked again when
     * hidden items come out or go, when the first strip is another and when what is on view changes.
     */
    private fun watchOutside() {
        val watching = PopupRules.watchingArea(onView.value, carrier)
        for (strip in strips) strip.watchOutside(expanded.value && strip.area == watching)
    }

    /**
     * The strip a press at [x], [y] on the screen landed on, of those on view (a press where an invisible window lies goes
     * to what is below it, and is not on the bar); null for a press on none of them.
     */
    private fun stripAt(x: Float, y: Float): AreaStrip? {
        val height = snap?.bar?.height() ?: 0
        val seen = strips.filter { it.area in onView.value }
        val area = PopupRules.pressedArea(x, y, seen.map { s -> s.locationOnScreen().let { StripFrame(s.area, it[0], it[1], s.params.width, height) } })
        return seen.firstOrNull { it.area == area }
    }

    /**
     * A click outside the bar while hidden items are out folds them away, unless a menu is open (it closes itself). To
     * the window that hears it a press on another strip is outside too: that one is on the bar, and is that strip's own.
     */
    private fun outsideClick(ev: MotionEvent) {
        if (menus.menuKey != null || !expanded.value) return
        if (stripAt(ev.rawX, ev.rawY) != null) return
        fold()
    }

    /** Hidden items go back behind ‹ and stay there: with their pin gone too, or the next start of the service opens them with no click. */
    private fun fold() {
        expanded.value = false; pinned = false
        if (Store.config.value.pinnedOpen) Store.update { it.copy(pinnedOpen = false) }
    }
    private var snap: BarSnapshot? = null
    private var overlayIds = emptySet<Int>()
    /** The windows in the status bar's shape whose root is not SystemUI's ([BarRules.findBar] passes them over). */
    private val notBar = HashSet<Int>()
    /** The areas whose strip the pointer is over: an Exit from one strip can arrive after the Enter of the next. */
    private var hoverAreas = emptySet<Position>()
    /** The pointer is over the bar. */
    private val hovering get() = hoverAreas.isNotEmpty()
    private var pinned = false
    private var started = false
    /** The bar is on screen as far as the last look at it said. A strip's measure can arrive after the bar has left. */
    private var showing = false

    /** The popups and the tooltip. */
    private val menus: MenuCoordinator = MenuCoordinator(ctx, main, wm, object : MenuCoordinator.Facts {
        override val snapshot get() = snap
        override val screenBounds get() = this@BarController.screenBounds()
        override val expanded get() = this@BarController.expanded.value
        override fun stripAt(x: Float, y: Float) = this@BarController.stripAt(x, y)
        override fun stripOf(id: String) = strips.firstOrNull { id in it.placed }
        override fun popupClosed() { if (!hovering && !pinned) { main.removeCallbacks(collapse); main.postDelayed(collapse, 600) } }
    }, desk = desk, overflowIds = overflow)

    private val scanNow = Runnable { scan() }
    private val quickCheck = Runnable { check(full = false) }
    /** The bar placed again by the reading it has: a strip's width changed, which is no change of the status bar's tree. */
    private val placeAgain = Runnable { check(full = false) }
    /**
     * Status bar icons come and go without window changes. Every 2 s while shown, refresh just the
     * spacer node (one call) and read the whole bar again only if it moved, or every 30 s.
     */
    private val poll = object : Runnable {
        override fun run() {
            if (!pm.isInteractive) return // screen off: nothing to show; SCREEN_ON restarts this
            val shown = strips.any { it.shown }
            if (shown) lightCheck() else check(full = false)
            main.postDelayed(this, if (shown) 2_000 else 5_000)
        }
    }
    private var lastFullScan = 0L
    private var lastTaskbar: Int? = -1
    /** The desktop bar's spacer node at the last scan: refreshing just this is a cheap "did anything move?" check. */
    private var spacerNode: AccessibilityNodeInfo? = null
    /** The app windows against the bar's lower edge and under the bar, as [check] last saw them. */
    private var neighbours = BarNeighbours()

    private fun lightCheck() {
        val s = snap ?: return scan()
        val node = spacerNode
        val step = BarRules.lightLook(hasSpacer = node != null, sinceFullMs = SystemClock.uptimeMillis() - lastFullScan)
        if (step == BarRules.LightLook.FULL) return scan()
        if (node == null || step == BarRules.LightLook.WINDOWS) return check(full = false)
        val since = SystemClock.uptimeMillis()
        val fresh = node.refresh()
        timed(BarRules.Call.REFRESH, since)
        if (!fresh) return scan()
        // Against the spacer's own last bounds: with the spacer squeezed to nothing, the free area is
        // the widest gap instead, and comparing with that would run a full scan every time.
        val r = Rect().also { node.getBoundsInScreen(it) }
        if (r.box() != s.spacer) scan()
    }
    /** A call into the status bar's process that took long on the main thread says so in the log, by its kind and length alone. */
    private fun timed(call: BarRules.Call, since: Long) { BarRules.slowCall(call, SystemClock.uptimeMillis() - since)?.let { Log.w(tag, it) } }

    private val expandOnHover = Runnable { if (hovering) expanded.value = true }
    private val collapse: Runnable = object : Runnable {
        override fun run() {
            // A slider held by a pointer that has wandered off the strip: its item stays where it is until it lets go.
            if (sliding) { main.postDelayed(this, 300); return }
            if (!hovering && menus.menuKey == null && expanded.value) {
                Log.i(tag, "collapse (pinned=$pinned autoCollapse=${Store.config.value.autoCollapseSec}s)")
                fold()
            }
        }
    }
    /**
     * The pointer came onto the bar or left it ([inside]), whichever strip said so: what a hover brings out, and what
     * its end lets fold away. A hover ends here only, for the pointer going and for the last strip under it going.
     */
    private fun barHover(inside: Boolean) {
        main.removeCallbacks(expandOnHover); main.removeCallbacks(collapse)
        if (inside) {
            if (Store.config.value.hiddenMode == HiddenMode.HOVER && !expanded.value && hiddenItems().isNotEmpty()) main.postDelayed(expandOnHover, 350)
        } else if (!pinned) main.postDelayed(collapse, 900)
        else {
            val secs = Store.config.value.autoCollapseSec
            if (secs > 0) main.postDelayed(collapse, secs * 1000L)
        }
    }
    /** A pointer holds an item's slider: between its first report and the one that says `done`. */
    private var sliding = false

    private val screen = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.action == Intent.ACTION_SCREEN_OFF) menus.closeMenu(now = true)
            awake.update()
            main.post(scanNow)
            if (i.action == Intent.ACTION_SCREEN_ON) {
                main.removeCallbacks(poll); main.postDelayed(poll, 2_000)
                // The chip's next change is timed on a clock that stops while the device sleeps: catch up.
                Chips.update(service)
            }
        }
    }
    fun start() {
        started = true
        lastConfig = Configuration(service.resources.configuration)
        // Pinned open with ‹ before a restart: open again.
        Store.config.value.let { if (it.pinnedOpen && it.hiddenMode != HiddenMode.SHOW_ALL) { expanded.value = true; pinned = true } }
        service.registerReceiver(screen, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        })
        colors.start()
        scope.launch { Store.config.collect { onConfig() } }
        awake.start()
        scan()
        main.postDelayed(poll, 2_000)
        // Last: what a type left behind when the service last ended, or the process with it (a mute of its own with no such
        // item placed any more, a Focus session past its end), it gives back now.
        if (!desk) for (t in Items.all) Ticker.guarded(t, "settle") { t.settle(Settle.SERVICE_STARTED) }
    }

    fun stop() {
        if (!started) return // stopped already: the status and the ticker may be a newer controller's by now
        started = false
        if (!desk) {
            BarLook.current.value = null
            BarStatus.current.value = BarStatus.STOPPED
            BarOverflow.ids.value = emptySet()
            DisplaysItem.follow(false)
        }
        overflow.value = emptySet()
        owedItems = emptySet()
        runCatching { service.unregisterReceiver(screen) }
        colors.stop()
        // Before the strip goes, which would ask keep awake for a wake lock in its place.
        awake.stop()
        leaveScreen()
        // Nothing is revealed once this controller is gone: the ticker outlives it, in the process.
        if (!desk) Ticker.revealHidden = false
        main.removeCallbacksAndMessages(null) // after closeMenu, which posts a collapse
        for (strip in strips) strip.window.destroy()
        scope.cancel()
    }

    /**
     * The strip leaves the screen, whatever the reason: the bar it sits in went away, or the service is going. The one
     * way off it: a new reason, or a new overlay that must go with the strip, is one edit here. The order is load-bearing
     * (HidePathTest): the popup and the tooltip go before the window that anchors them, the pointer's holds end before
     * the release or Exit that would have ended them is lost, and the ticker stops last.
     */
    private fun leaveScreen() {
        menus.closeMenu(now = true)
        menus.hideTip()
        cancelDrag() // the strip's window goes, and with it the release that would end a drag
        // and the Exit that would end a hover: what only the pointer held out doesn't come back with the bar.
        hoverAreas = emptySet(); main.removeCallbacks(expandOnHover)
        if (!pinned && expanded.value) expanded.value = false
        showing = false // before the windows go: a measure on its way finds the bar gone
        for (strip in strips) strip.hide()
        noteOnView()
        // Readings still to come were for a strip that is gone: its return asks again.
        colors.stripLeft()
        awake.update()
        if (desk) Ticker.stop(who) else Ticker.stop("bar")
    }

    /**
     * One strip's window goes while the bar stays: its area went out of use, or has no room. What hangs from it goes
     * before the window that anchors it, and what the pointer held in it ends, as when the bar leaves; what it held in
     * another strip stays. The bar's own ending is [leaveScreen]'s alone.
     */
    private fun leave(strip: AreaStrip) {
        if (!strip.shown) return
        menus.closeFor(strip)
        if (dragFrom?.strip === strip) cancelDrag() // its window takes the release with it
        if (strip.area in hoverAreas) events.getValue(strip).hover(false) // and the Exit
        strip.hide()
        strip.dropped = emptySet() // what it had no room for goes with it
        noteOnView()
        publishOverflow()
    }

    /**
     * Which strips are on view is asked again: a strip was measured, or went. The first of them hears a press outside the
     * bar. The bar's colours are read only while one is: the colour reader is told here when the first comes or the last
     * goes, and the readings owed meanwhile come then.
     */
    private var colorEmpty = true

    private fun noteOnView() {
        onView.value = strips.filter { it.shown && !it.pending && !it.empty }.mapTo(mutableSetOf()) { it.area }
        watchOutside()
        val emptyNow = onView.value.isEmpty() && !com.meridian11.books.bentobar.items.Claims.claim.value.whole
        if (emptyNow != colorEmpty) {
            colorEmpty = emptyNow
            trace("strip ${if (!emptyNow) "on view" else "off view"}")
            colors.contentChanged(emptyNow)
        }
    }

    /** The first strip says what the areas with no window would draw now, each time it is composed. */
    private fun owe(ids: Set<String>) {
        if (ids != owedItems) { owedItems = ids; publishOverflow() }
    }

    /**
     * What has no room right now, for Settings' rows and the ‹ menu: every strip's own and what the areas with no window
     * are owed, as one set. A ‹ coming or going changes a strip's width, so the bar is placed again, and only when the set
     * changed: by the reading it has, since nothing of the status bar's own tree changed with it.
     */
    private fun publishOverflow() {
        val ids = strips.flatMapTo(mutableSetOf()) { it.dropped } + owedItems
        if (overflow.value != ids) { overflow.value = ids; main.post(placeAgain) }
    }

    /** Window events, logged only where asked for: `adb shell setprop log.tag.BentoBarEvents DEBUG`. */
    private val EVENTS_TAG = "BentoBarEvents"

    fun onEvent(e: AccessibilityEvent) {
        if (tracing) trace("event windows id=${e.windowId} changes=0x${Integer.toHexString(e.windowChanges)} ours=${e.windowId in overlayIds}")
        when (e.eventType) {
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (Log.isLoggable(EVENTS_TAG, Log.DEBUG)) Log.d(EVENTS_TAG, "windows changed id=${e.windowId} changes=0x${Integer.toHexString(e.windowChanges)} ours=${e.windowId in overlayIds}")
                if (e.windowId in overlayIds) return // our own windows resizing
                // Event-driven 180 ms debounce: let the app/theme transition settle, then check once (no polling loop).
                if (e.windowChanges and (SWITCHED or RELEVANT) != 0) colors.scheduleDebounced()
                // Only windows appearing, going or moving can hide or cover the bar; titles, focus
                // and stacking changes (every page load, every terminal command) can't.
                if (e.windowChanges and RELEVANT == 0) return
                // The status bar animates in and out: look again as the animation settles.
                main.removeCallbacks(quickCheck)
                for (delay in longArrayOf(100, 450, 900)) main.postDelayed(quickCheck, delay)
            }
        }
    }

    /** The configuration the last change brought, against which the next one is told apart ([BarRules.afterConfig]). */
    private var lastConfig: Configuration? = null

    /**
     * Rotation, density or resolution: a menu or tooltip placed for the old display would be off, so close them, and the
     * bar may look different. A keyboard attached or taken off is none of that: the bar is only looked at again.
     */
    fun onConfigChanged(newConfig: Configuration) {
        val diff = lastConfig?.diff(newConfig) ?: 0
        lastConfig = Configuration(newConfig)
        val step = BarRules.afterConfig(diff)
        Log.i(tag, "configuration changed 0x${Integer.toHexString(diff)}: ${step.name.lowercase()}")
        if (step == BarRules.AfterConfig.RESET) { menus.closeMenu(now = true); menus.hideTip(now = true) }
        main.postDelayed(scanNow, 200)
        // Event-driven 180 ms debounce on light/dark or display configuration changes.
        colors.scheduleDebounced()
    }

    private var lastGeometry: BarRules.Geometry? = null
    private var lastWanted: Boolean? = null
    private var lastLook: BarRules.LookInputs? = null
    private var lastChip: BarRules.ChipInputs? = null

    private fun onConfig() {
        if (!started) return
        DisplaysItem.follow(true)
        colors.onConfig()
        // Switched to Show everything (or presenting) with hidden items out: nothing can fold them back.
        Store.config.value.let { if ((it.hiddenMode == HiddenMode.SHOW_ALL || it.presenting) && expanded.value) fold() }
        // Every Store write lands here, and a label saves on every key: the look, the bar and the chip are asked again only
        // when what each reads of the layout changed.
        val cfg = Store.config.value
        BarRules.lookInputs(cfg).let { if (it != lastLook) { lastLook = it; colors.applyLook() } }
        if (Ticker.running) Ticker.refresh()
        val w = wanted(cfg)
        BarRules.geometry(cfg).let { if (it != lastGeometry || w != lastWanted) { lastGeometry = it; lastWanted = w; scan() } }
        BarRules.chipInputs(cfg).let { if (it != lastChip) { lastChip = it; Chips.update(service) } }
    }

    // ---- where the status bar is -------------------------------------------------------------

    private fun scan() = check(full = true)

    /**
     * The one window title BentoBar reads (AGENTS.md, Least privilege), and only so that the screenshot preview doesn't
     * count as a shade. [BarRules.decide] asks it of a big system window over the bar's free area and nothing else;
     * the title is compared here, never logged or kept.
     */
    private fun isScreenshotPreview(w: AccessibilityWindowInfo) =
        w.type == AccessibilityWindowInfo.TYPE_SYSTEM && w.title?.contains("Screenshot", ignoreCase = true) == true

    /**
     * Where the status bar is and whether to show the strip. A cheap pass reads just the window list;
     * the status bar's node tree is read only when [full] or the bar window itself changed.
     */
    private fun check(full: Boolean) {
        if (!started) return
        val metrics = if (desk) null else wm.currentWindowMetrics
        val screen = screenBounds()
        val screenW = screen.width()
        val screenH = screen.height()
        val inset = metrics?.windowInsets?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
        val maxH = (if (inset > 0) inset else (48 * density).toInt()) + 4
        val windows = runCatching { if (desk) service.windowsOnAllDisplays.get(displayId).orEmpty() else service.windows }.getOrDefault(emptyList())
        // Plain facts from here on: what kind each window is and where, and nothing of what is in it.
        val listed = windows.map { StatusBarScan.fact(it) }
        overlayIds = listed.filter { it.kind == WindowFact.Kind.OVERLAY }.map { it.id }.toSet()
        // A window found not to be SystemUI's is passed over while it is listed; one that left the list is forgotten.
        notBar.retainAll(listed.mapTo(HashSet()) { it.id })
        var barFact = if (desk) {
            StatusBarScan.findTaskbar(windows, screenW, screenH, (TASKBAR_MAX_DP * density).toInt())?.let { listed[windows.indexOf(it)] }
        } else {
            BarRules.findBar(listed, screenW, maxH, notBar)
        }
        if (desk && barFact?.id != lastTaskbar) {
            lastTaskbar = barFact?.id
            Log.i(tag, "taskbar ${barFact?.box?.toShortString() ?: "none"} on ${screenW}x$screenH, ${windows.size} windows")
        }
        val prev = snap
        // A see-through panel open over everything (a Samsung tablet's edge panel) takes the status bar out of the
        // list, but the bar still shows: the strip stays as it was.
        val panel = !desk && listed.any { w ->
            w.kind == WindowFact.Kind.SYSTEM && StatusBarScan.overhangs(w.box.left, w.box.top, w.box.right, w.box.bottom, screenW, screenH)
        }
        var s: BarSnapshot? = if (barFact == null && panel) prev else null
        while (barFact != null) {
            if (BarRules.keepsReading(full, prev, barFact)) { s = prev; break }
            lastFullScan = SystemClock.uptimeMillis()
            // Without content-change events the node cache can go stale: read the status bar fresh.
            service.clearCache()
            val since = SystemClock.uptimeMillis()
            val scanned = runCatching {
                if (desk) StatusBarScan.scanTaskbar(windows[listed.indexOf(barFact)])
                else StatusBarScan.scan(windows[listed.indexOf(barFact)], cutouts(), phoneEdge())
            }.onFailure { Log.w(tag, "scan failed", it) }.getOrNull()
            timed(BarRules.Call.SCAN, since)
            if (!desk && scanned?.notTheBar == true) {
                // Another app's window in the bar's shape: nothing of it was read but whose it is, and the next one is asked.
                Log.w(tag, "a window in the status bar's place is not SystemUI's: passed over")
                notBar += barFact.id
                barFact = BarRules.findBar(listed, screenW, maxH, notBar)
                continue
            }
            // A reading kept from before has no node (a scan without a tree brought none).
            spacerNode = scanned?.spacerNode
            s = BarRules.settled(scanned?.snapshot, prev)
            break
        }
        if (s == null) spacerNode = null
        if (s != null && s.summary != BarRules.NO_TREE) {
            val corner = if (s.cap != null) StatusBarScan.corner(display())?.let { (it - pillInset()).coerceAtLeast(0).toFloat() } else null
            pillCorner.floatValue = corner ?: -1f
        }
        snap = s
        // A phone's bar holds the strip to a few items, fewer beside the Now Bar's chip (BarRules.cap).
        // A reading with no tree knows nothing of the chip: the last limit stands.
        if (s != null && s.summary != BarRules.NO_TREE && s.cap != itemCap.value) {
            itemCap.value = s.cap
            Log.i(tag, "items at most ${s.cap ?: "any"}")
        }
        val cfg = Store.config.value
        val interactive = pm.isInteractive
        val locked = km.isKeyguardLocked
        val factsListed = if (desk) listed.filter { it.kind != WindowFact.Kind.APPLICATION } else listed
        val d = BarRules.decide(BarFacts(factsListed, s, prev, cfg.enabled && wanted(cfg), interactive, locked, neighbours)) {
            isScreenshotPreview(windows[listed.indexOf(it)]) ||
                (!desk && StatusBarScan.overhangs(it.box.left, it.box.top, it.box.right, it.box.bottom, screenW, screenH))
        }
        if (!desk) d.status?.let { BarStatus.current.value = it }
        neighbours = d.neighbours
        if (d.show) {
            showing = true
            place(s!!, screenW)
            // A new status bar window or settled neighbour window: routed into the unified 180 ms debounced scheduler.
            if (d.read == BarRules.Read.NEW_BAR_WINDOW) colors.readSoon(ColorWatch.Cause.QUICK, 250)
            else if (d.read == BarRules.Read.WINDOWS_MOVED) colors.windowsMoved()
        } else {
            if (strips.any { it.shown }) Log.i(tag, "bar hidden (statusBar=${s != null} covered=${d.cover?.box?.toShortString()} " +
                "enabled=${cfg.enabled} interactive=$interactive locked=$locked)")
            leaveScreen()
        }
    }

    /** adb `debug trace on|off`: logs every move and resize with its cause, to chase jitter. */
    private var tracing = false
    private var lastWhere = ""
    /** What the strip was last placed by: a new width is placed by the same. */
    private var lastPlace: Pair<BarSnapshot, Int>? = null
    private fun trace(what: String) { if (tracing) Log.i(tag, "trace ${SystemClock.uptimeMillis() % 100_000} $what") }

    private fun place(s: BarSnapshot, screenW: Int) {
        lastPlace = s to screenW
        val cfg = if (desk) Store.config.value.asRightArea() else Store.config.value
        val gap = (6 * density).toInt()
        // Without a pill the strip's ends are only room for the highlight's round ends: the window reaches that much
        // further out, into the gap, so the items stay 6 dp from the free area's edges as they always were.
        val ends = (STRIP_PILL_PADDING.value * density).toInt()
        // Which strips there are, where and how wide is one rule's answer, carried out here: a window for each area in
        // use that has room. Each fits its part of the free area: items, the pill's own padding and (decided by the
        // strip, from what fits) room for ‹.
        val a = BarRules.arrange(s.free.left, s.free.right, screenW, gap, out = if (cfg.pill == Pill.NONE) ends else 0, ends = ends,
            between = gap, least = (30 * density).toInt() + 2 * ends, home = cfg.homeArea(), inUse = cfg.areasInUse(),
            strips = strips.associate { it.area to it.state() })
        firstBudget.intValue = a.spots.first().budget
        heightDp.value = (s.bar.height() / density).dp
        if (tracing) {
            val where = "free=${s.free.toShortString()} ${a.spots.joinToString(" ") { "${word(it.area)} x=${it.x} maxW=${it.budget}" }} [${s.summary}]"
            if (where != lastWhere) { trace("place $where"); lastWhere = where }
        }
        // Which strip is the first and which areas are owed only name areas, and are said before any window goes or comes:
        // a window that is added has the watch for presses outside the bar in its params already, as the one strip's had.
        val before = carrier
        carrier = a.carrier
        // Hidden items are out and the first strip is another now: that one hears a press outside the bar.
        if (carrier != before) watchOutside()
        owed.value = a.owed
        val held = awakeWindow()
        placedAreas = a.spots.map { it.area }
        // The window that keeps the screen on is about to go: the flag is on the next one first, or the wake lock holds.
        if (held != null && strips.any { it.window === held && it.area in a.leave }) awake.update()
        for (strip in strips) if (strip.area in a.leave) leave(strip)
        // A strip keeps what it had no room for while the bar is off the screen. An area that went out of use or lost its
        // room meanwhile has no window to say otherwise: nothing of it is left to publish.
        val stale = strips.filter { s -> s.dropped.isNotEmpty() && a.spots.none { it.area == s.area } }
        if (stale.isNotEmpty()) { for (strip in stale) strip.dropped = emptySet(); publishOverflow() }
        // A strip that gets wider, or comes, takes its room after the others have moved or narrowed: asked for the other way
        // round, it stood for a frame or two in room its neighbour had not left yet.
        for (spot in BarRules.givingWayFirst(a.spots, strips.filter { it.shown }.associate { it.area to it.params.width })) {
            val strip = strips.first { it.area == spot.area }
            val p = strip.params
            p.height = s.bar.height()
            p.y = s.bar.top
            p.gravity = Gravity.TOP or when (spot.area) { Position.RIGHT -> Gravity.RIGHT; Position.LEFT -> Gravity.LEFT; Position.CENTER -> Gravity.CENTER_HORIZONTAL }
            p.x = spot.x
            // Exactly as wide as its content last measured (never WRAP_CONTENT), set with where it stands: one move.
            if (p.width != spot.width) { trace("${word(spot.area)} width ${p.width} -> ${spot.width}"); p.width = spot.width }
            strip.maxWidth.intValue = spot.budget
            if (!strip.shown) strip.show { StripHost(strip) } else strip.relayout()
        }
        // Android refused an area's window while the others have theirs: the status says so, and the next placing tries again.
        refused = a.spots.any { spot -> strips.none { it.area == spot.area && it.shown } }
        // Strips came and went: whether the bar draws anything is asked again. A new window counts as drawing until its
        // first measure says whether it has content.
        stripEmpty = strips.none { it.draws }
        if (!desk) BarStatus.current.value = status()
        // The strips that were up have left and Android refused the ones in their place: the bar is off the screen.
        if (!a.first && strips.none { it.shown }) leaveScreen()
        // Android refused the window (the service is going): nothing is on screen, so nothing may run or go online.
        // The next look at the bar tries again.
        if (strips.none { it.shown }) { if (!desk) BarStatus.current.value = BarStatus.STOPPED; return }
        // Once for each placing, after every window it shows or moves is up: which strip is visible may have changed with
        // it, or with the measure that asked for it.
        awake.update()
        if (a.first) {
            // Back on screen (after a full-screen app, the lock screen, a covering panel): the bar may
            // look different now, or only in a while (after an unlock it kept the lock screen's look for
            // seconds), and a reading owed while hidden is taken here.
            // Strip just returned to screen (unlock, wake, fullscreen exit): routed into the unified debounced scheduler.
            colors.readSoon(ColorWatch.Cause.SLOW, 250)
            if (desk) Ticker.start(who) else Ticker.start("bar")
            Log.i(tag, "bar shown: bar=${s.bar.toShortString()} free=${s.free.toShortString()} [${s.summary}]")
        }
    }

    /** An area as the user's word for it, for the trace and the dump. */
    private fun word(area: Position) = when (area) { Position.RIGHT -> "right"; Position.LEFT -> "left"; Position.CENTER -> "middle" }

    // ---- the strip ---------------------------------------------------------------------------

    fun hiddenItems(): List<ItemConfig> {
        val states = Ticker.states.value
        return Store.config.value.behindChevron { states[it.id]?.active == true }
    }

    @Composable
    private fun StripHost(strip: AreaStrip) {
        val storedCfg by Store.config.collectAsState()
        val rawCfg = if (desk) storedCfg.asRightArea() else storedCfg
        val states by Ticker.states.collectAsState()
        // Items another app shows itself (items/Claims) are left out here, while that app holds them. That app draws on
        // the device's own screen only, so an external display keeps its whole strip.
        val held by com.meridian11.books.bentobar.items.Claims.claim.collectAsState()
        val claim = if (desk) com.meridian11.books.bentobar.items.ClaimRules.Claim() else held
        val entries = { list: List<ItemConfig> -> list.map { StripEntry(it, states[it.id] ?: Ticker.placeholder(it)) } }
        // While dragging, the bar shows the order the item would land in.
        val items = (dragPreview.value?.let { (id, at) -> rawCfg.items.moved(id, Section.SHOWN, at) } ?: rawCfg.items)
            .filter { com.meridian11.books.bentobar.items.ClaimRules.inStrip(it.id, claim) }
        val cfg = rawCfg.copy(items = items)
        val active = { item: ItemConfig -> states[item.id]?.active == true }
        // An area with no room has no window, and what it would draw now must not be out of reach: it is owed to the first
        // strip. Decided here, so a rule that starts to hold in such an area is heard at once; told once it is applied.
        val owes = if (strip.area == carrier) cfg.owedIds(owed.value, active, expanded.value) else emptySet()
        SideEffect { if (strip.area == carrier) owe(owes) }
        // Its own area's items, and a ‹ for what it has no room for itself: a placed strip's lack of room is not another's
        // business. The first strip's ‹ is also there for what is owed, for what waits behind the ‹ of an area with no window,
        // and for presenting's ‹ when the home area has no window.
        val plan = cfg.stripPlan(strip.area, active, expanded.value,
            strip.dropped.isNotEmpty() || (strip.area == carrier && cfg.carrierOverflow(owed.value, owes, active)))
        // Beside a phone's Now Bar the room left of the camera holds one item or a ‹, never both (241 px there, 112 of
        // them a ‹'s): the one item shows as it is set to, wider than the room if it must (the user's choice: the strip
        // then reaches toward the camera), and the rest wait for the chip to go.
        val besideChip = !desk && itemCap.value == BarRules.PHONE_ITEMS_BESIDE_CHIP
        val shownEntries = entries(plan.visible)
        val revealedEntries = entries(plan.revealed)
        // The one rule for an empty strip: what it puts on the screen, never how many entries it has.
        // The empty capsule shows once: in the home area, or the first strip's while the home area has no window, and not
        // beside another area's items.
        // With no ‹ (beside a phone's Now Bar), items that had no room are not drawn either: a strip that kept none of them
        // is empty, never a pill with nothing in it.
        val chevronShown = plan.chevron && !besideChip
        val kept = if (chevronShown) shownEntries + revealedEntries else shownEntries.filter { it.item.id !in strip.dropped }
        val drawn = !claim.whole && StripContent.drawn(kept, chevronShown, look.value.pill,
            home = strip.area == StripContent.capsuleArea(cfg.homeArea(), carrier, owed.value) && (onView.value - strip.area).isEmpty())
        // While the window is invisible nothing draws, and the remeasure Compose hands to the next draw would wait for it for
        // good. Measuring still runs, if it is asked for: the rule above is heard as soon as there is something to draw.
        val view = LocalView.current
        SideEffect { if (StripContent.measureAgain(strip.empty, drawn)) view.requestLayout() }
        // Its reach is known when its items are laid out, before its width is. It is read as state where the width is
        // reported, so a fit that changed under an unchanged width (an item gone, a ‹ come) is still heard.
        val reach = remember { mutableIntStateOf(0) }
        MeasuredStrip(bias = when (strip.area) { Position.RIGHT -> 1f; Position.CENTER -> 0f; Position.LEFT -> -1f },
            onWidth = { w ->
                val empty = StripContent.empty(w, drawn)
                val r = reach.intValue
                val window = strip.generation
                if (w != strip.measured || empty != strip.empty || strip.pending || r != strip.reach) main.post { applyWidth(strip, window, w, empty, r) }
            }) {
            if (claim.whole) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier) else Strip(
                visible = shownEntries,
                revealed = if (besideChip) emptyList() else revealedEntries,
                showChevron = plan.chevron && !besideChip,
                // The first strip's ‹ also comes and goes for the areas with no room. With several areas in use it keeps
                // a ‹'s room whatever it draws, so that what it keeps, and with it the room behind it, never follows that ‹.
                chevronAlways = !besideChip && (plan.chevronAlways || (!desk && strip.area == carrier && cfg.areasInUse().size > 1)),
                chevronReservePx = if (besideChip) 0 else (30 * density).toInt(),
                expanded = plan.open,
                chevronOnLeft = strip.area != Position.LEFT,
                look = look.value,
                maxWidthPx = strip.maxWidth.intValue,
                heightDp = heightDp.value,
                events = events.getValue(strip),
                onOverflow = { ids ->
                    val window = strip.generation
                    main.post { if (strip.shown && window == strip.generation) { strip.dropped = ids; publishOverflow() } }
                },
                // The item a popup belongs to: an item's popup and its right-click menu are the item's, the ‹ menu is ‹'s.
                open = menus.menuKey?.owner?.ifEmpty { null }.takeIf { menus.menuStrip === strip },
                onReach = { reach.intValue = it },
                maxItems = if (desk) Int.MAX_VALUE else itemCap.value ?: Int.MAX_VALUE,
                atLeast = if (besideChip) 1 else 0,
                cornerPx = if (desk) -1f else pillCorner.floatValue,
            )
        }
    }

    /**
     * No strip draws anything ([AreaStrip.draws]: a strip shown and not measured yet counts as drawing, until its first
     * measure says). A strip with nothing to draw ([StripContent.empty]: every item off, only rule items that don't apply
     * now, only blank items) has its window made invisible rather than left up empty, which is what Android's threat
     * detection looks for ("imperceptible content" from an accessibility service). Its content keeps being measured, so
     * it shows again as soon as there's something to draw ([StripHost] asks for that measure). The status says so; keep
     * awake and the colours go by which strips are on view ([onView]), where a strip not measured yet counts as nothing.
     */
    private var stripEmpty = false
    /** An area with a place has no window: Android refused it at the last placing. */
    private var refused = false

    private fun status() = StripContent.status(refused, empty = strips.any { it.shown } && stripEmpty, noRoom = firstBudget.intValue == 0)

    /**
     * A strip measured its content: what it measured is kept on the strip, and the bar is placed again by it. [window] is
     * the strip's [AreaStrip.generation] when it was measured.
     */
    private fun applyWidth(strip: AreaStrip, window: Int, w: Int, empty: Boolean, reach: Int) {
        if (!strip.shown || window != strip.generation) return // it left meanwhile, or left and came back: another window's measure
        strip.measured = w; strip.empty = empty; strip.reach = reach; strip.pending = false
        strip.setContentVisible(!empty) // the one place a strip's window becomes visible, or invisible again
        noteOnView() // and the colour reader hears of it, if it was the first on view or the last
        stripEmpty = strips.none { it.draws }
        // Placed again first, then keep awake is told once, by the placing: told before, it would choose by the placing
        // that is about to change, and take a wake lock and let it go within one measure.
        val placing = if (showing) lastPlace else null // never puts back a bar that has left
        if (placing != null) place(placing.first, placing.second) else awake.update()
        if (started && strips.any { it.shown } && !desk) BarStatus.current.value = status()
    }

    private var dragFrom: Drag? = null
    private var dragCenters: Map<String, Float> = emptyMap()
    private fun display() = service.getSystemService(android.hardware.display.DisplayManager::class.java)?.getDisplay(displayId)
    private fun cutouts() = StatusBarScan.cutouts(display())

    /** The pill's gap to the bar's top and bottom, in px. */
    private fun pillInset() = (STRIP_PILL_INSET.value * density).toInt()

    /**
     * Where a phone's bar starts its room, in px from each end (`BarRules.parse`'s edge): so far in that the pill's gap to
     * the screen's side is its gap to the top, tucked into the rounded corner; the strip keeps 6 dp to its room's edges,
     * so this is less than nothing. Null where the display has no rounded corner (one bar height then).
     */
    private fun phoneEdge(): Int? = StatusBarScan.corner(display())?.let { pillInset() - (6 * density).toInt() }

    /**
     * The pill's corner radius in px on a phone's bar: the screen's corner less the pill's gap to it, so that the pill's
     * curve runs parallel to the screen's. Negative: the round ends of a capsule (any other bar).
     */
    private val pillCorner = mutableFloatStateOf(-1f)

    /** The most items a strip shows on this bar ([BarSnapshot.cap]); null: as many as have room. */
    private val itemCap = mutableStateOf<Int?>(null)

    /** While an item is dragged: its id and the index it would land at, for the strip's live order. */
    private val dragPreview = mutableStateOf<Pair<String, Int>?>(null)

    /** Ends a drag without moving anything: the order drawn is the saved one again. */
    private fun cancelDrag() { dragPreview.value = null; dragFrom = null; dragCenters = emptyMap() }

    /**
     * The one drag: its item, where that stood when the drag began, and the strip it is in. [from] and the others' centres
     * are places in that strip's window, so a drag is never carried on from another strip.
     */
    private class Drag(val id: String, val from: Rect, val strip: AreaStrip)

    /** What the pointer does on one strip: the same for each, but for the window its popups hang from and where its items stand. */
    private inner class AreaEvents(val strip: AreaStrip) : StripEvents {
        private val placed = strip.placed

        override fun placed(id: String, at: Rect) { placed[id] = at }

        override fun gone(id: String) { placed -= id }

        /**
         * An item fades in only in a strip already on screen. One composed while the window is still invisible (just
         * shown and not measured yet, or empty) starts whole: its fade's first frame was drawn, transparent, as the window
         * turned visible, and on a phone the frames after it waited for the next input, so the strip stood as an empty
         * pill until a tap (seen after the bar hid and came back as a charger went in).
         */
        override val appearing: Boolean get() = !strip.pending && !strip.empty

        override fun click(item: ItemConfig, at: Rect) {
            placed[item.id] = at
            // A click ends the hover's tooltip, whatever it does next (a screenshot must not catch it).
            menus.hideTip(now = true)
            val type = Items.of(item.type) ?: return
            val clicked = Ticker.guarded(type, "onClick") { type.onClick(item) } ?: return
            if (clicked) { Ticker.refresh(); return }
            if (type.menu == null) return
            menus.toggleMenu(strip, MenuKey.Item(item.id), at, type.menuWidthDp) { host -> ItemMenu(item.id, host) }
        }

        override fun context(item: ItemConfig, at: Rect) {
            placed[item.id] = at
            menus.toggleMenu(strip, MenuKey.ItemContext(item.id), at, 280) { host ->
                ItemContextMenu(item.id, host) {
                    val type = Items.of(item.type)
                    if (type?.menu != null) { menus.closeMenu(dissolve = true); menus.toggleMenu(strip, MenuKey.Item(item.id), at, type.menuWidthDp) { h -> ItemMenu(item.id, h) } }
                }
            }
        }

        override fun scroll(item: ItemConfig, steps: Int) {
            Items.of(item.type)?.let { t -> Ticker.guarded(t, "onScroll") { t.onScroll(item, steps) } }
            Ticker.refresh()
        }

        /** The slider in the bar: the item sets what it stands for, and only that item is drawn again (no sampler runs for a drag). */
        override fun slide(item: ItemConfig, level: Float, done: Boolean) {
            sliding = !done
            menus.hideTip()
            Items.of(item.type)?.let { t -> Ticker.guarded(t, "onSlide") { t.onSlide(item, level, done) } }
            Ticker.refresh(item)
        }

        override fun chevron(at: Rect) {
            // While presenting, or with nothing behind it (show everything, or ‹ only for items that
            // don't fit, in this area or owed to it), ‹ opens the menu.
            val hidden = hiddenItems()
            Store.config.value.let { if (chevronOpensMenu(it.presenting, it.hiddenMode, expanded.value, hidden.isNotEmpty(), hidden.any { h -> h.area == strip.area })) return chevronContext(at) }
            val next = !expanded.value
            expanded.value = next
            pinned = next
            if (Store.config.value.pinnedOpen != next) Store.update { it.copy(pinnedOpen = next) }
            main.removeCallbacks(collapse)
            val secs = Store.config.value.autoCollapseSec
            if (next && secs > 0) main.postDelayed(collapse, secs * 1000L)
        }

        override fun chevronContext(at: Rect) = menus.barMenu(strip, at, everything = false)

        /**
         * A drag in the bar. While it moves, the strip previews the new order ([dragPreview]), so
         * the other items slide aside; on release that order is saved. The landing place is judged
         * against where the items were when the drag began (a snapshot), not their moving slots,
         * so it can't flip back and forth at a boundary. Only items in the bar move this way;
         * ones out on their own or revealed from ‹ keep their section.
         */
        override fun drag(item: ItemConfig, dx: Float, done: Boolean) {
            menus.hideTip()
            if (dragFrom?.id != item.id || dragFrom?.strip !== strip) {
                val r = placed[item.id]
                dragFrom = r?.let { Drag(item.id, Rect(it), strip) }
                dragCenters = placed.filterKeys { it != item.id }.mapValues { it.value.exactCenterX() }
            }
            val from = dragFrom?.from
            val cfg = Store.config.value
            // It lands among its own area's items; with every item in one area those are all the others, as they always were.
            val others = cfg.items.filter { it.section == Section.SHOWN && it.id != item.id }
            val index = if (item.section != Section.SHOWN || from == null) null
                else StripDrag.index(from.exactCenterX() + dx, others.map { it.id }, overflow.value, dragCenters,
                    mine = others.filter { desk || it.area == item.area }.map { it.id }.toSet(),
                    now = cfg.items.takeWhile { it.id != item.id }.count { it.section == Section.SHOWN })
            if (!done) {
                if (index != null && dragPreview.value != (item.id to index)) dragPreview.value = item.id to index
                return
            }
            trace("drag ${item.type} dx=${dx.toInt()} -> index $index")
            if (index != null) Store.move(item.id, Section.SHOWN, index)
            cancelDrag()
        }

        override fun dragTakenAway(item: ItemConfig) { if (dragFrom?.id == item.id && dragFrom?.strip === strip) cancelDrag() }

        override fun gapClick(key: String) {
            val at = placed[key] ?: return
            if (key == "chevron") { chevron(at); return }
            click(Store.config.value.items.firstOrNull { it.id == key } ?: return, at)
        }

        override fun wheel(up: Boolean) {
            val cfg = Store.config.value
            if (cfg.presenting || cfg.hiddenMode == HiddenMode.SHOW_ALL || hiddenItems().isEmpty()) return
            if (up == expanded.value) return
            if (up) { expanded.value = true; pinned = false } else fold()
        }

        override fun itemHover(item: ItemConfig, at: Rect, inside: Boolean) = menus.itemHover(strip, item, at, inside, sliding)

        override fun hover(inside: Boolean) {
            trace("hover $inside ${word(strip.area)}")
            val (areas, bar) = PopupRules.hoverChanged(hoverAreas, strip.area, inside)
            hoverAreas = areas
            // Onto this strip or off it with the pointer over another one as well: to the bar it is where it was. The
            // tooltip of the strip it left ends all the same; one the other strip is waiting to show is not this one's.
            if (bar == null && !inside) menus.hideTip(strip)
            if (bar == null) return
            if (!inside) menus.hideTip() // the pointer left the bar: even an item that has gone, and can't say so itself
            barHover(bar)
        }
    }

    private val events = strips.associateWith { AreaEvents(it) }

    /**
     * The "BentoBar menu" entry (a keyboard shortcut the user binds in the system's shortcut
     * settings): BentoBar's menu listing every item, focused for arrows and Enter. Again closes it.
     * False when the strip isn't showing.
     */
    fun openBarMenu(): Boolean {
        val strip = carrierStrip()
        if (!started || !strip.shown) return false
        // Under the strip's end next to the system icons (its start when the strip is on the left).
        val w = strip.params.width
        val h = strip.params.height
        val at = if (strip.area == Position.LEFT) Rect(0, 0, 1, h) else Rect(w - 1, 0, w, h)
        menus.barMenu(strip, at, everything = true)
        return true
    }

    /** Dynamic Notch ([com.meridian11.books.bentobar.items.ItemsProvider]): runs [id]'s click or opens its popup at [onScreen]. */
    fun openAt(id: String, onScreen: Rect, hover: Boolean = false): Boolean {
        if (!started) return false
        if (Store.config.value.color.reads) colors.scheduleDebounced(0L, followUp = false)
        return menus.openAt(carrierStrip(), id, onScreen, hover)
    }

    /** Closes the popup last opened via [openAt], if it is still open. */
    fun closeShared() = menus.closeShared()

    // ---- tests (adb only) --------------------------------------------------------------------

    fun debug(cmd: List<String>): String {
        fun first(type: String) = Store.config.value.items.firstOrNull { it.type == type || it.id == type }
        // What names no item goes to the carrier's strip; what names one, to the strip that drew it.
        val strip = carrierStrip()
        val events = events.getValue(strip)
        // A hook for one strip can name its area (left, middle, right), whose strip must be on screen; with no word it is the
        // carrier's, as it was with one strip.
        fun stripOf(area: String?) = if (area == null) strip else strips.firstOrNull { it.shown && word(it.area) == area }
        return when (cmd.firstOrNull()) {
            "dump" -> "snap=$snap look=${look.value} expanded=${expanded.value} menu=${menus.menuKey} shown=${strips.any { it.shown }} empty=$stripEmpty " +
                "carrier=${word(carrier)} owed=${owed.value.map { word(it) }} " + strips.joinToString(" ") {
                    "${word(it.area)}[shown=${it.shown} empty=${it.empty} pending=${it.pending} width=${it.params.width} x=${it.params.x} " +
                        "budget=${it.maxWidth.intValue} placed=${it.placed}]"
                }
            "open", "ctx" -> {
                val item = first(cmd.getOrElse(1) { "" }) ?: return "no such item"
                val drew = strips.firstOrNull { item.id in it.placed } ?: return "item not drawn yet"
                val at = drew.placed.getValue(item.id)
                this.events.getValue(drew).let { if (cmd[0] == "open") it.click(item, at) else it.context(item, at) }; "ok"
            }
            "tip" -> {
                val item = first(cmd.getOrElse(1) { "" }) ?: return "no such item"
                val drew = strips.firstOrNull { item.id in it.placed } ?: return "item not drawn yet"
                val at = drew.placed.getValue(item.id)
                if (cmd.getOrNull(2) == "off") menus.hideTip(now = true) else menus.showTooltip(drew, item, at); "ok"
            }
            "chevron" -> { val on = stripOf(cmd.getOrNull(1)) ?: return "no such strip"; this.events.getValue(on).chevron(Rect()); "expanded=${expanded.value}" }
            "scroll" -> {
                val item = first(cmd.getOrElse(1) { "" }) ?: return "no such item"
                events.scroll(item, cmd.getOrNull(2)?.toIntOrNull() ?: 1); "ok"
            }
            "barmenu" -> { events.chevronContext(strip.placed["chevron"] ?: Rect(0, 0, 40, 40)); "ok" }
            "hover" -> { val on = stripOf(cmd.getOrNull(2)) ?: return "no such strip"; this.events.getValue(on).hover(cmd.getOrNull(1) == "on"); "ok" }
            "close" -> { menus.closeMenu(); "ok" }
            "solid" -> { MenuWindow.solid = cmd.getOrNull(1) != "off"; "solid=${MenuWindow.solid}" }
            "scan" -> { scan(); "snap=$snap" }
            "sample" -> { colors.sampleNow(); "sampling" }
            "semblur" -> {
                SemBlur.enabled = cmd.getOrNull(1) != "off"
                "semblur=${SemBlur.wanted} available=${SemBlur.available}"
            }
            "batteryprobe" -> service.getSystemService(android.os.BatteryManager::class.java).let { bm ->
                (6..12).joinToString(" ") { "$it=${runCatching { bm.getIntProperty(it) }.getOrElse { e -> e.javaClass.simpleName }}" }
            }
            "batteryextras" -> service.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))?.extras?.let { x ->
                x.keySet().sorted().joinToString(" ") { k -> "$k=${@Suppress("DEPRECATION") x.get(k)}" }
            } ?: "none"
            "trace" -> { tracing = cmd.getOrNull(1) != "off"; "trace=$tracing" }
            else -> "unknown"
        }
    }

    companion object {
        /** A desktop taskbar is no taller than this (DeX's is about 26 dp). */
        private const val TASKBAR_MAX_DP = 96
        /** Another window took the focus or became the active one: usually another app in front. */
        private const val SWITCHED = AccessibilityEvent.WINDOWS_CHANGE_FOCUSED or AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
        private const val RELEVANT = AccessibilityEvent.WINDOWS_CHANGE_ADDED or AccessibilityEvent.WINDOWS_CHANGE_REMOVED or
            AccessibilityEvent.WINDOWS_CHANGE_BOUNDS
    }
}
