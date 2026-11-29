package com.meridian11.books.bentobar.ai

import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.meridian11.books.bentobar.BuildConfig
import com.meridian11.books.bentobar.data.NanoCatalogEntry
import com.meridian11.books.bentobar.data.NanoResult
import com.meridian11.books.bentobar.data.NanoRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/** Availability of on-device Gemini Nano via Android AICore. */
enum class NanoAvailability {
    CHECKING,
    AVAILABLE,
    DOWNLOADABLE,
    DOWNLOADING,
    UNAVAILABLE,
}

/** Progress updates emitted while downloading Gemini Nano through AICore. */
sealed interface NanoDownloadEvent {
    data object Started : NanoDownloadEvent
    data class Progress(val downloadedMb: Int) : NanoDownloadEvent
    data object Completed : NanoDownloadEvent
    data class Failed(val message: String?) : NanoDownloadEvent
}

/** Outcome of an on-device natural-language query. */
sealed interface NanoQueryOutcome {
    data class Ok(val result: NanoResult) : NanoQueryOutcome
    data class Failed(val message: String?) : NanoQueryOutcome
}

/**
 * Thin wrapper around ML Kit's on-device Gemini Nano Prompt API (backed by Android AICore).
 * Runs strictly off the main thread and degrades cleanly to [NanoAvailability.UNAVAILABLE]
 * on devices or test environments where AICore is absent.
 */
class NanoClient {
    @Volatile
    private var client: GenerativeModel? = null

    private fun model(): GenerativeModel? {
        client?.let { return it }
        return synchronized(this) {
            client ?: runCatching { Generation.getClient() }
                .onFailure { Log.w("BentoBar", "nano client init failed: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()?.also { client = it }
        }
    }

    /** Checks whether Gemini Nano is ready, downloadable, or unavailable on this device. */
    suspend fun checkAvailability(): NanoAvailability = withContext(Dispatchers.Default) {
        val m = model() ?: return@withContext NanoAvailability.UNAVAILABLE
        runCatching {
            val st = m.checkStatus()
            Log.i("BentoBar", "nano status=$st")
            when (st) {
                FeatureStatus.AVAILABLE -> NanoAvailability.AVAILABLE
                FeatureStatus.DOWNLOADABLE -> NanoAvailability.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> NanoAvailability.DOWNLOADING
                else -> NanoAvailability.UNAVAILABLE
            }
        }.onFailure {
            Log.w("BentoBar", "nano checkStatus failed: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(NanoAvailability.UNAVAILABLE)
    }

    /** Requests AICore to download the on-device Gemini Nano model. */
    fun download(): Flow<NanoDownloadEvent> = flow {
        val m = model()
        if (m == null) {
            emit(NanoDownloadEvent.Failed("AICore unavailable"))
            return@flow
        }
        try {
            m.download().collect { status ->
                when (status) {
                    is DownloadStatus.DownloadStarted -> emit(NanoDownloadEvent.Started)
                    is DownloadStatus.DownloadProgress -> {
                        val mb = (status.totalBytesDownloaded / (1024L * 1024L)).toInt().coerceAtLeast(0)
                        emit(NanoDownloadEvent.Progress(mb))
                    }
                    DownloadStatus.DownloadCompleted -> emit(NanoDownloadEvent.Completed)
                    is DownloadStatus.DownloadFailed -> emit(NanoDownloadEvent.Failed(status.e.message))
                }
            }
        } catch (t: Throwable) {
            emit(NanoDownloadEvent.Failed(t.message))
        }
    }.flowOn(Dispatchers.Default)

    /** Runs a natural-language search / item-creation query locally on Gemini Nano. */
    suspend fun ask(
        query: String,
        catalog: List<NanoCatalogEntry>,
        now: LocalDateTime = LocalDateTime.now(),
    ): NanoQueryOutcome = withContext(Dispatchers.Default) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext NanoQueryOutcome.Ok(NanoResult())
        val m = model() ?: return@withContext NanoQueryOutcome.Failed("AICore unavailable")
        try {
            val prompt = NanoRules.prompt(q, catalog, now)
            val response = m.generateContent(prompt)
            val rawText = response.candidates.firstOrNull()?.text.orEmpty()
            if (BuildConfig.DEBUG) Log.d("BentoBar", "nano raw(${rawText.length}): ${rawText.take(300)}")
            NanoQueryOutcome.Ok(NanoRules.parse(rawText))
        } catch (t: Throwable) {
            if (BuildConfig.DEBUG) Log.w("BentoBar", "nano failed: ${t.javaClass.simpleName}: ${t.message}")
            NanoQueryOutcome.Failed(t.message)
        }
    }

    /** Releases native AICore client resources. */
    fun close() {
        val m = synchronized(this) { client.also { client = null } }
        runCatching { m?.close() }
    }
}
