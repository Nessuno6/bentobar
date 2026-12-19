package com.meridian11.books.bentobar.items

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import com.meridian11.books.bentobar.data.Kept
import com.meridian11.books.bentobar.items.DevicesRules.Device
import java.util.concurrent.Executors

/**
 * Device batteries' link to the user's other devices, powered by Better Ecosystem Services'
 * "Connected devices" plugin (`com.deangelis.betterecosystemservices.devices`).
 *
 * Better Ecosystem Services handles discovery, end-to-end encryption, LAN Wi-Fi, Wi-Fi Direct, and
 * Firebase Internet Relay automatically across all paired devices. BentoBar observes BES's live
 * ContentProvider for instant updates and pushes its own rich local battery readings (including
 * Shizuku/root Buds, Watch, and charging cases) into BES whenever they change.
 */
object Link {
    private const val KEPT = "link"
    private const val KEY_ENABLED = "bes_enabled"
    private val BES_URI: Uri = Uri.parse(DeviceLinkRules.BES_URI)

    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "BentoBarBesLink").apply { isDaemon = true } }

    @Volatile private var started = false
    @Volatile private var enabled = true
    @Volatile private var enabledLoaded = false
    @Volatile private var observerRegistered = false

    @Volatile var state: DeviceLinkRules.State = DeviceLinkRules.State.WAITING; private set
    @Volatile var peers: List<String> = emptyList(); private set
    @Volatile private var rows: List<DeviceLinkRules.RemoteRow> = emptyList()

    @Volatile private var lastPullAt = 0L
    @Volatile private var lastPushAt = 0L
    @Volatile private var lastPushPayload: String? = null

    /** Display label of the currently connected peer(s), or null if none are reporting. */
    val peer: String? get() = DeviceLinkRules.peerLabel(peers)

    /** True while receiving live batteries from at least one paired BES device. */
    val linked: Boolean get() = state == DeviceLinkRules.State.CONNECTED

    /** True while enabled and ready, waiting for paired BES devices to report. */
    val waiting: Boolean get() = state == DeviceLinkRules.State.WAITING

    /** True when BES connections are paused from BES's Device links tile. */
    val paused: Boolean get() = state == DeviceLinkRules.State.PAUSED

    private val observer = object : ContentObserver(main) {
        override fun onChange(selfChange: Boolean) {
            if (!enabled) return
            io.execute { pull(force = true) }
        }
    }

    /** Remote devices from Better Ecosystem Services as rows of Device batteries, deduplicated against [own]. */
    fun devices(own: List<Device>): List<Device> {
        ensureStarted()
        if (!enabled || state != DeviceLinkRules.State.CONNECTED) return emptyList()
        return DeviceLinkRules.incoming(rows, own)
    }

    /** Periodic tick from BarService / DevicesItem: keeps observer wired and pushes/pulls on cadence. */
    fun follow(now: Long) {
        ensureStarted()
        if (!enabled) return
        val needPull = lastPullAt == 0L || now - lastPullAt >= DeviceLinkRules.PULL_EVERY_MS
        val needPush = lastPushAt == 0L || now - lastPushAt >= DeviceLinkRules.PUSH_EVERY_MS
        if (!needPull && !needPush) return
        io.execute {
            if (needPush) pushLocal(force = false)
            if (needPull) pull(force = false)
        }
    }

    /** Called by DevicesItem whenever local peripherals change so paired devices hear immediately. */
    fun onLocalDevicesChanged() {
        ensureStarted()
        if (!enabled) return
        io.execute { pushLocal(force = false) }
    }

    /**
     * Synchronously pushes [own] + self + saved cases to Better Ecosystem Services from a background
     * worker (e.g. `WidgetUpdater` or `BesRefreshReceiver`), ensuring the push finishes before the
     * job or broadcast completes and Android can freeze the process.
     */
    fun pushLocalNow(own: List<Device>? = null, force: Boolean = false) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            io.execute { pushLocal(force = force, preReadOwn = own) }
            return
        }
        loadEnabled()
        if (!enabled) return
        registerObserverIfPossible()
        pushLocal(force = force, preReadOwn = own)
    }

    /** Turns the BES device link on, refreshes immediately, and returns true if BES is ready (false if setup is needed). */
    fun enable(): Boolean {
        ensureStarted()
        enabled = true
        persistEnabled(true)
        io.execute {
            registerObserverIfPossible()
            pushLocal(force = true)
            callRefresh()
            pull(force = true)
        }
        return state == DeviceLinkRules.State.CONNECTED || state == DeviceLinkRules.State.WAITING
    }

    /** Turns the BES device link off inside BentoBar without affecting Better Ecosystem Services itself. */
    fun unlink() {
        enabled = false
        persistEnabled(false)
        rows = emptyList()
        peers = emptyList()
        state = DeviceLinkRules.State.OFF
        lastPushPayload = null
        main.post { changed(notifyWidgets = true) }
    }

    /** Forces an immediate bidirectional sync with Better Ecosystem Services. */
    fun refreshNow() {
        ensureStarted()
        if (!enabled) return
        io.execute {
            registerObserverIfPossible()
            pushLocal(force = true)
            callRefresh()
            pull(force = true)
        }
    }

    /** Intent that opens the appropriate Better Ecosystem Services screen (or its GitHub Releases page if not installed). */
    fun besIntent(context: Context): Intent {
        if (!isPackageInstalled(context, DeviceLinkRules.BES_PACKAGE)) {
            return Intent(Intent.ACTION_VIEW, Uri.parse(DeviceLinkRules.BES_RELEASES_URL))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent().apply {
            component = ComponentName(DeviceLinkRules.BES_PACKAGE, DeviceLinkRules.BES_MAIN_ACTIVITY)
            putExtra(DeviceLinkRules.BES_EXTRA_PAGE, DeviceLinkRules.besPageFor(state))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** Opens Better Ecosystem Services (or its releases page if not installed). */
    fun openBes(context: Context) {
        runCatching { context.startActivity(besIntent(context)) }
    }

    private fun ensureStarted() {
        if (started) return
        synchronized(this) {
            if (started) return
            started = true
        }
        io.execute {
            loadEnabled()
            if (enabled) {
                registerObserverIfPossible()
                pull(force = true)
                pushLocal(force = true)
            } else {
                state = DeviceLinkRules.State.OFF
                main.post { changed(notifyWidgets = false) }
            }
        }
    }

    private fun loadEnabled() {
        if (enabledLoaded) return
        enabledLoaded = true
        val saved = runCatching { Kept.own(KEPT).read(KEY_ENABLED)?.text }.getOrNull()
        enabled = saved != "0"
    }

    private fun persistEnabled(on: Boolean) {
        io.execute {
            runCatching { Kept.own(KEPT).write(KEY_ENABLED, if (on) "1" else "0", System.currentTimeMillis()) }
        }
    }

    private fun registerObserverIfPossible() {
        if (observerRegistered) return
        if (!isPackageInstalled(Env.app, DeviceLinkRules.BES_PACKAGE)) return
        val ok = runCatching {
            Env.app.contentResolver.registerContentObserver(BES_URI, true, observer)
        }.isSuccess
        if (ok) observerRegistered = true
    }

    private fun isPackageInstalled(ctx: Context, pkg: String): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

    private fun pull(force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (!force && lastPullAt != 0L && now - lastPullAt < DeviceLinkRules.PULL_EVERY_MS) return
        lastPullAt = now

        if (!enabled) {
            updateSnapshot(DeviceLinkRules.State.OFF, emptyList(), emptyList())
            return
        }
        val app = Env.app
        val besInstalled = isPackageInstalled(app, DeviceLinkRules.BES_PACKAGE)
        if (!besInstalled) {
            updateSnapshot(DeviceLinkRules.State.BES_MISSING, emptyList(), emptyList())
            return
        }
        registerObserverIfPossible()
        val pluginInstalledPm = isPackageInstalled(app, DeviceLinkRules.BES_PLUGIN_PACKAGE)

        var pluginInstalled = pluginInstalledPm
        var paired = false
        var besPaused = false
        var peerNames = emptyList<String>()
        val parsed = ArrayList<DeviceLinkRules.RemoteRow>()

        val queried = runCatching {
            app.contentResolver.query(BES_URI, null, null, null, null)?.use { c ->
                val extras = c.extras
                if (extras != null && !extras.isEmpty) {
                    if (extras.containsKey(DeviceLinkRules.EXTRA_PLUGIN_INSTALLED)) {
                        pluginInstalled = extras.getBoolean(DeviceLinkRules.EXTRA_PLUGIN_INSTALLED, pluginInstalledPm)
                    }
                    paired = extras.getBoolean(DeviceLinkRules.EXTRA_PAIRED, false)
                    besPaused = extras.getBoolean(DeviceLinkRules.EXTRA_PAUSED, false)
                    peerNames = extras.getStringArrayList(DeviceLinkRules.EXTRA_PEER_NAMES)?.toList().orEmpty()
                }
                val iPeerId = c.getColumnIndex("peer_id")
                val iPeerName = c.getColumnIndex("peer_name")
                val iPeerVia = c.getColumnIndex("peer_via")
                val iIsSelf = c.getColumnIndex("is_self")
                val iKind = c.getColumnIndex("kind")
                val iName = c.getColumnIndex("name")
                val iPercent = c.getColumnIndex("percent")
                val iCharging = c.getColumnIndex("charging")
                val iSpeed = c.getColumnIndex("speed")
                val iEarL = c.getColumnIndex("ear_left")
                val iEarR = c.getColumnIndex("ear_right")
                val iEarLC = c.getColumnIndex("ear_left_chg")
                val iEarRC = c.getColumnIndex("ear_right_chg")
                val iCasePct = c.getColumnIndex("case_percent")
                val iCaseChg = c.getColumnIndex("case_charging")
                val iUpdated = c.getColumnIndex("updated_at")
                while (c.moveToNext()) {
                    parsed += DeviceLinkRules.RemoteRow(
                        peerId = if (iPeerId >= 0) c.getString(iPeerId).orEmpty() else "",
                        peerName = if (iPeerName >= 0) c.getString(iPeerName).orEmpty() else "",
                        peerVia = if (iPeerVia >= 0) c.getString(iPeerVia).orEmpty() else "offline",
                        isSelf = iIsSelf >= 0 && c.getInt(iIsSelf) != 0,
                        kind = if (iKind >= 0) c.getString(iKind).orEmpty() else "other",
                        name = if (iName >= 0) c.getString(iName).orEmpty() else "",
                        percent = if (iPercent >= 0) c.getInt(iPercent) else -1,
                        charging = iCharging >= 0 && c.getInt(iCharging) != 0,
                        speed = if (iSpeed >= 0) c.getInt(iSpeed) else 0,
                        earLeft = if (iEarL >= 0) c.getInt(iEarL) else -1,
                        earRight = if (iEarR >= 0) c.getInt(iEarR) else -1,
                        earLeftCharging = iEarLC >= 0 && c.getInt(iEarLC) != 0,
                        earRightCharging = iEarRC >= 0 && c.getInt(iEarRC) != 0,
                        casePercent = if (iCasePct >= 0) c.getInt(iCasePct) else -1,
                        caseCharging = iCaseChg >= 0 && c.getInt(iCaseChg) != 0,
                        updatedAt = if (iUpdated >= 0) c.getLong(iUpdated) else 0L,
                    )
                }
            } != null
        }.getOrDefault(false)

        if (!queried) {
            updateSnapshot(
                if (!pluginInstalledPm) DeviceLinkRules.State.PLUGIN_MISSING else DeviceLinkRules.State.WAITING,
                emptyList(),
                emptyList(),
            )
            return
        }

        val resolvedPeers = if (peerNames.isNotEmpty()) peerNames else parsed.map { it.peerName }.filter { it.isNotBlank() }.distinct()
        val nextState = DeviceLinkRules.resolveState(
            enabled = enabled,
            besInstalled = true,
            pluginInstalled = pluginInstalled,
            paired = paired,
            paused = besPaused,
            hasRemoteDevices = parsed.isNotEmpty(),
        )
        for ((name, level, chg) in DeviceLinkRules.incomingCases(parsed)) {
            Cases.saw(name, level, chg)
        }
        updateSnapshot(nextState, resolvedPeers, parsed)
    }

    private fun updateSnapshot(
        nextState: DeviceLinkRules.State,
        nextPeers: List<String>,
        nextRows: List<DeviceLinkRules.RemoteRow>,
    ) {
        val stateChanged = nextState != state || nextPeers != peers
        val rowsChanged = nextRows != rows
        state = nextState
        peers = nextPeers
        rows = nextRows
        if (stateChanged || rowsChanged) {
            main.post { changed(notifyWidgets = rowsChanged || stateChanged) }
        }
    }

    private fun pushLocal(force: Boolean, preReadOwn: List<Device>? = null) {
        val app = Env.app
        if (!enabled || !isPackageInstalled(app, DeviceLinkRules.BES_PACKAGE)) return
        if (!isPackageInstalled(app, DeviceLinkRules.BES_PLUGIN_PACKAGE)) return
        val self = readSelfDevice(app)
        val own = preReadOwn ?: runCatching { DevicesItem.forOtherApps() }.getOrDefault(emptyList())
        val cases = Cases.all().associate { it.name to (it.level to Cases.charging(it.name)) }
        val payload = DeviceLinkRules.encodePushPayload(self, own, cases)
        val now = SystemClock.elapsedRealtime()
        if (!force && payload == lastPushPayload && now - lastPushAt < DeviceLinkRules.PULL_EVERY_MS) return
        if (!force && payload == lastPushPayload && now - lastPushAt < 3_000L) return
        val ok = runCatching {
            val args = Bundle().apply { putString(DeviceLinkRules.EXTRA_PAYLOAD, payload) }
            val res = app.contentResolver.call(BES_URI, DeviceLinkRules.METHOD_PUSH, null, args)
            res?.getBoolean(DeviceLinkRules.EXTRA_OK, false) == true
        }.getOrDefault(false)
        if (ok) {
            lastPushPayload = payload
            lastPushAt = now
        }
    }

    private fun callRefresh() {
        val app = Env.app
        if (!isPackageInstalled(app, DeviceLinkRules.BES_PACKAGE)) return
        runCatching { app.contentResolver.call(BES_URI, DeviceLinkRules.METHOD_REFRESH, null, null) }
    }

    private fun readSelfDevice(app: Context): Device? {
        val battery = runCatching {
            app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return null
        val l = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val level = if (l >= 0 && scale > 0) (l * 100 / scale).coerceIn(0, 100) else return null
        val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            (status == BatteryManager.BATTERY_STATUS_FULL && plugged != 0)
        val name = runCatching { Settings.Global.getString(app.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL
        val kind = if (app.resources.configuration.smallestScreenWidthDp >= 600) DevicesRules.Kind.TABLET else DevicesRules.Kind.PHONE
        val speed = if (charging && plugged != 0) {
            ChargeSpeed.of(battery.getIntExtra("charger_type", 0), battery.getBooleanExtra("hv_charger", false))
        } else null
        return Device("self", name, kind, level, charging, speed = speed)
    }

    private fun changed(notifyWidgets: Boolean) {
        if (notifyWidgets) com.meridian11.books.bentobar.widget.WidgetUpdater.changed()
        Ticker.refresh()
        com.meridian11.books.bentobar.tile.LinkTile.refresh(Env.app)
    }

    /** Test hook (debug builds): link state and remote kinds/levels, with no device names. */
    fun debugLine(): String {
        val r = rows
        return "state=$state peers=${peers.size} " +
            (if (r.isEmpty()) "nothing" else r.joinToString(" ") { "${it.kind}=${it.percent}${if (it.charging) "c" else ""}" })
    }
}
