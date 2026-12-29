package com.threadmind.app.ai

import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.threadmind.app.ai.AiException.Kind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

sealed interface NanoStatus {
    data object Checking : NanoStatus
    data class Ready(val model: String) : NanoStatus
    data object Downloadable : NanoStatus
    data class Downloading(val megabytes: Long) : NanoStatus
    data class Unavailable(val reason: String) : NanoStatus
}

/** Gemini Nano, run on the phone by Android AICore. No key, no account, and message text stays on the device. */
class NanoEngine : AiEngine {
    private val model by lazy { Generation.getClient() }

    suspend fun status(): NanoStatus = try {
        when (model.checkStatus()) {
            FeatureStatus.AVAILABLE -> NanoStatus.Ready(runCatching { model.getBaseModelName() }.getOrDefault("Gemini Nano"))
            FeatureStatus.DOWNLOADABLE -> NanoStatus.Downloadable
            FeatureStatus.DOWNLOADING -> NanoStatus.Downloading(0)
            else -> NanoStatus.Unavailable("Gemini Nano isn't available yet. Update \"Android AICore\" in the Play Store, restart the phone, and give it a few minutes on Wi-Fi.")
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        NanoStatus.Unavailable(explain(e).message.orEmpty())
    }

    fun download(): Flow<NanoStatus> = flow {
        emit(NanoStatus.Downloading(0))
        model.download().collect { s ->
            when (s) {
                is DownloadStatus.DownloadProgress -> emit(NanoStatus.Downloading(s.totalBytesDownloaded / 1_000_000))
                is DownloadStatus.DownloadFailed -> emit(NanoStatus.Unavailable("Download failed: ${explain(s.e).message}"))
                DownloadStatus.DownloadCompleted -> emit(status())
                else -> Unit
            }
        }
    }.catch { emit(NanoStatus.Unavailable("Download failed: ${explain(it).message}")) }

    private var tokenLimit = 0

    override suspend fun promptBudget(maxOutputTokens: Int): Int {
        if (tokenLimit == 0) {
            tokenLimit = try { model.getTokenLimit() } catch (e: CancellationException) { throw e } catch (e: Exception) { 0 }
        }
        val limit = if (tokenLimit > 0) tokenLimit else 4000
        // About 3 characters per token leaves room for names, dates and emoji.
        return ((limit - maxOutputTokens - 100) * 3).coerceIn(1500, 24_000)
    }

    override fun stream(request: AiRequest): Flow<String> = flow {
        var attempt = 0
        while (true) {
            val text = StringBuilder()
            try {
                val part = TextPart(request.prompt)
                val builder = request.image?.let { GenerateContentRequest.Builder(ImagePart(it), part) } ?: GenerateContentRequest.Builder(part)
                builder.temperature = request.temperature
                builder.maxOutputTokens = request.maxOutputTokens
                model.generateContentStream(builder.build()).collect { chunk ->
                    text.append(chunk.candidates.firstOrNull()?.text.orEmpty())
                    if (text.isNotEmpty()) emit(text.toString())
                }
                if (text.isBlank()) throw AiException(Kind.BLOCKED, "Gemini Nano returned nothing for this text. Try rephrasing or using fewer messages.")
                return@flow
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // AICore rate-limits bursts; it says how long to wait.
                if (e !is GenAiException || e.errorCode != ErrorCode.BUSY || text.isNotEmpty() || ++attempt > 6) throw explain(e)
                delay(e.retryDelay.toMillis().takeIf { it > 0 }?.coerceAtMost(60_000) ?: (1000L shl attempt))
            }
        }
    }

    private fun explain(e: Throwable): AiException {
        if (e is AiException) return e
        val code = (e as? GenAiException)?.errorCode
        return when (code) {
            ErrorCode.REQUEST_TOO_LARGE -> AiException(Kind.TOO_LARGE, "That was too much text for one request.", e)
            ErrorCode.BUSY -> AiException(Kind.QUOTA, "Gemini Nano is busy. Wait a moment and retry.", e)
            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED ->
                AiException(Kind.QUOTA, "Android's battery limit for on-device AI was reached. Try again in about an hour.", e)
            ErrorCode.BACKGROUND_USE_BLOCKED -> AiException(Kind.BACKGROUND, "Gemini Nano only runs while ThreadMind is open on screen. Retry now.", e)
            ErrorCode.REQUEST_PROCESSING_ERROR, ErrorCode.RESPONSE_PROCESSING_ERROR, ErrorCode.RESPONSE_GENERATION_ERROR ->
                AiException(Kind.BLOCKED, "Gemini Nano declined or couldn't process this text.", e)
            ErrorCode.NOT_AVAILABLE, ErrorCode.FEATURE_NOT_FOUND ->
                AiException(Kind.NOT_READY, "Gemini Nano isn't set up yet. Check its status in Settings.", e)
            ErrorCode.NOT_ENOUGH_DISK_SPACE -> AiException(Kind.NOT_READY, "Not enough free storage for Gemini Nano.", e)
            ErrorCode.NEEDS_SYSTEM_UPDATE, ErrorCode.AICORE_INCOMPATIBLE ->
                AiException(Kind.NOT_READY, "Update \"Android AICore\" in the Play Store, then restart the phone.", e)
            else -> AiException(Kind.OTHER, "On-device AI error${code?.let { " $it" }.orEmpty()}: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }
}
