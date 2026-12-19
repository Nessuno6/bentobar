package com.meridian11.books.bentobar.items

import android.content.Context
import android.os.Process
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * BentoBar's UserService run by Shizuku under shell (`uid=2000`) or root (`uid=0`) privileges. Runs in a separate
 * Shizuku-managed process; never logs what it reads and never modifies system state.
 */
class ShizukuService(private val context: Context?) : IPrivilegedService.Stub() {
    @Suppress("unused")
    constructor() : this(null)

    override fun uid(): Int = Process.myUid()

    override fun run(command: String, timeoutMs: Int): String {
        val result = execProcess(listOf("sh", "-c", command), timeoutMs.toLong().coerceIn(500L, 15_000L))
            ?: return PrivRules.encode(-1, "")
        return PrivRules.encode(result.exitCode, result.output)
    }

    override fun batteries(): String {
        val direct = runCatching { RootTool.readBatteries(context) }
        direct.getOrNull()?.let { return it }
        val err = direct.exceptionOrNull()
        val cause = err?.cause ?: err
        // On non-rooted Samsung One UI devices running Shizuku as shell (uid=2000), semGetDeviceBatteryInfos()
        // throws SecurityException because SEM_BATTERY_INFO is signature|privileged. Fall back to shell-permitted
        // READ_LOGS (DeviceBatteryInfoService / BatteryWidget) and DUMP (bluetooth_manager SemMetadata).
        if (cause is SecurityException || Process.myUid() != 0) {
            val fallback = runCatching { readShellFallback() }.getOrNull()
            if (fallback != null) return fallback
        }
        return "error\t${cause?.javaClass?.simpleName ?: "Exception"}\n"
    }

    private fun readShellFallback(): String? {
        val logcat = execProcess(
            listOf(
                "logcat", "-d", "-s",
                "DeviceBatteryInfoService",
                "BluetoothDeviceBatteryManager",
                "BatteryWidget/DeviceInfoManager",
                "BatteryWidget/GalaxyBudsTypeConverter",
            ),
            5_000L,
        )?.takeIf { it.exitCode == 0 }?.output.orEmpty()
        val semMeta = execProcess(
            listOf("sh", "-c", "dumpsys bluetooth_manager | sed -n '/^SemMetadata:/,/^SilenceDeviceManager:/p'"),
            5_000L,
        )?.takeIf { it.exitCode == 0 }?.output.orEmpty()
        if (logcat.isEmpty() && semMeta.isEmpty()) return null
        val selfName = runCatching {
            context?.contentResolver?.let { cr ->
                android.provider.Settings.Global.getString(cr, android.provider.Settings.Global.DEVICE_NAME)
            }
        }.getOrNull().orEmpty()
        return CompanionFallbackRules.parse(logcat, semMeta, selfName)
    }

    override fun destroy() {
        exitProcess(0)
    }
}

/** Runs [argv] on the calling thread, draining output concurrently so large outputs can't stall [waitFor]. */
internal fun execProcess(argv: List<String>, timeoutMs: Long): PrivRules.Result? {
    var process: java.lang.Process? = null
    return try {
        val p = ProcessBuilder(argv).redirectErrorStream(true).start()
        process = p
        val out = StringBuilder()
        val reader = Thread({
            runCatching {
                p.inputStream.bufferedReader().use { r ->
                    val buf = CharArray(4096)
                    while (true) {
                        val n = r.read(buf)
                        if (n < 0) break
                        out.append(buf, 0, n)
                    }
                }
            }
        }, "BentoBar proc read").apply { isDaemon = true; start() }
        if (!p.waitFor(timeoutMs, TimeUnit.MILLISECONDS)) {
            p.destroyForcibly()
            reader.join(200)
            return null
        }
        reader.join(500)
        PrivRules.Result(p.exitValue(), out.toString())
    } catch (_: Exception) {
        process?.destroyForcibly()
        null
    }
}
