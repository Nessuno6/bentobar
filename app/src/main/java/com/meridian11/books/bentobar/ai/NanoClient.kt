package com.meridian11.books.bentobar.ai

import android.util.Log
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.meridian11.books.bentobar.BuildConfig
import com.meridian11.books.bentobar.data.NanoCatalogEntry
import com.meridian11.books.bentobar.data.NanoResult
import com.meridian11.books.bentobar.data.NanoRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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

/** Categorized failure reasons from [GenAiException.ErrorCode] so the UI can act on them. */
enum class NanoErrorReason {
    BACKGROUND_BLOCKED,
    BUSY,
    QUOTA,
    UPDATE_REQUIRED,
    OTHER,
}

/** Outcome of an on-device natural-language query. */
sealed interface NanoQueryOutcome {
    data class Ok(val result: NanoResult) : NanoQueryOutcome
    data class Failed(val reason: NanoErrorReason, val code: Int? = null, val message: String? = null) : NanoQueryOutcome
}

/**
 * Wrapper around ML Kit's on-device Gemini Nano Prompt API (backed by Android AICore).
 * Uses [shared] across screens so the Binder session and [GenerativeModel.warmup] state are kept
 * alive across tab switches instead of torn down on every recomposition.
 */
class NanoClient {
    companion object {
        private const val TAG = "BentoBar"
        val shared = NanoClient()
    }

    @Volatile
    private var client: GenerativeModel? = null
    @Volatile
    private var warmed = false

    private fun model(): GenerativeModel? {
        client?.let { return it }
        return synchronized(this) {
            client ?: runCatching { Generation.getClient() }
                .onFailure { Log.w(TAG, "nano client init failed: ${it.javaClass.simpleName}: ${it.message}") }
                .getOrNull()?.also { client = it }
        }
    }

    /** Checks whether Gemini Nano is ready, downloadable, or unavailable, and warms it up once ready. */
    suspend fun checkAvailability(): NanoAvailability = withContext(Dispatchers.Default) {
        val m = model() ?: return@withContext NanoAvailability.UNAVAILABLE
        runCatching {
            val st = m.checkStatus()
            Log.i(TAG, "nano status=$st")
            when (st) {
                FeatureStatus.AVAILABLE -> {
                    if (!warmed) {
                        warmed = true
                        runCatching { m.warmup() }.onFailure {
                            warmed = false
                            Log.w(TAG, "nano warmup skipped: ${it.javaClass.simpleName}: ${it.message}")
                        }
                    }
                    NanoAvailability.AVAILABLE
                }
                FeatureStatus.DOWNLOADABLE -> NanoAvailability.DOWNLOADABLE
                FeatureStatus.DOWNLOADING -> NanoAvailability.DOWNLOADING
                else -> NanoAvailability.UNAVAILABLE
            }
        }.onFailure {
            Log.w(TAG, "nano checkStatus failed: ${it.javaClass.simpleName}: ${it.message}")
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
                    DownloadStatus.DownloadCompleted -> {
                        runCatching { m.warmup(); warmed = true }
                        emit(NanoDownloadEvent.Completed)
                    }
                    is DownloadStatus.DownloadFailed -> emit(NanoDownloadEvent.Failed(status.e.message))
                }
            }
        } catch (t: Throwable) {
            emit(NanoDownloadEvent.Failed(t.message))
        }
    }.flowOn(Dispatchers.Default)

    /**
     * Runs a natural-language search / item-creation query locally on Gemini Nano using deterministic
     * decoding (temperature = 0, topK = 1, maxOutputTokens = 256). Automatically retries once on
     * [GenAiException.ErrorCode.BUSY] or [GenAiException.ErrorCode.REQUEST_TOO_LARGE].
     */
    suspend fun ask(
        query: String,
        catalog: List<NanoCatalogEntry>,
        now: LocalDateTime = LocalDateTime.now(),
    ): NanoQueryOutcome = withContext(Dispatchers.Default) {
        val q = query.trim()
        if (q.isEmpty()) return@withContext NanoQueryOutcome.Ok(NanoResult())
        val m = model() ?: return@withContext NanoQueryOutcome.Failed(NanoErrorReason.OTHER, message = "AICore unavailable")

        suspend fun runPrompt(promptText: String): String {
            val request = generateContentRequest(TextPart(promptText)) {
                temperature = 0.0f
                topK = 1
                maxOutputTokens = 256
                candidateCount = 1
                enableThinking = false
            }
            val response = m.generateContent(request)
            val raw = response.candidates.firstOrNull()?.text.orEmpty()
            if (BuildConfig.DEBUG) Log.d(TAG, "nano raw(${raw.length}): ${raw.take(300)}")
            return raw
        }

        val fullPrompt = NanoRules.prompt(q, catalog, now)
        try {
            return@withContext NanoQueryOutcome.Ok(NanoRules.parse(runPrompt(fullPrompt)))
        } catch (e: GenAiException) {
            Log.w(TAG, "nano GenAiException code=${e.errorCode}: ${e.message}")
            when (e.errorCode) {
                GenAiException.ErrorCode.BUSY -> {
                    val waitMs = runCatching { e.retryDelay.toMillis() }.getOrDefault(700L).coerceIn(400L, 2500L)
                    delay(waitMs)
                    return@withContext runCatching { NanoQueryOutcome.Ok(NanoRules.parse(runPrompt(fullPrompt))) }
                        .getOrElse { ex -> mapException(ex) }
                }
                GenAiException.ErrorCode.REQUEST_TOO_LARGE -> {
                    val shortPrompt = NanoRules.minimalPrompt(q, catalog, now)
                    return@withContext runCatching { NanoQueryOutcome.Ok(NanoRules.parse(runPrompt(shortPrompt))) }
                        .getOrElse { ex -> mapException(ex) }
                }
                else -> return@withContext mapException(e)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "nano failed: ${t.javaClass.simpleName}: ${t.message}")
            return@withContext mapException(t)
        }
    }

    private fun mapException(t: Throwable): NanoQueryOutcome.Failed {
        val e = t as? GenAiException ?: return NanoQueryOutcome.Failed(NanoErrorReason.OTHER, message = t.message)
        val reason = when (e.errorCode) {
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> NanoErrorReason.BACKGROUND_BLOCKED
            GenAiException.ErrorCode.BUSY -> NanoErrorReason.BUSY
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> NanoErrorReason.QUOTA
            GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
            GenAiException.ErrorCode.AICORE_INCOMPATIBLE -> NanoErrorReason.UPDATE_REQUIRED
            else -> NanoErrorReason.OTHER
        }
        return NanoQueryOutcome.Failed(reason, code = e.errorCode, message = e.message)
    }

    /** Releases native AICore client resources. */
    fun close() {
        warmed = false
        val m = synchronized(this) { client.also { client = null } }
        runCatching { m?.close() }
    }
}
