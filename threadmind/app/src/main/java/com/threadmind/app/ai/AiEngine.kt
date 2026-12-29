package com.threadmind.app.ai

import android.graphics.Bitmap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.last

class AiException(val kind: Kind, message: String, cause: Throwable? = null) : Exception(message, cause) {
    enum class Kind { TOO_LARGE, QUOTA, NOT_READY, BLOCKED, BACKGROUND, OTHER }
}

data class AiRequest(val prompt: String, val image: Bitmap? = null, val maxOutputTokens: Int = 600, val temperature: Float = 0.3f)

interface AiEngine {
    /** Characters of prompt that fit beside [maxOutputTokens] of answer. An estimate: callers shrink on TOO_LARGE. */
    suspend fun promptBudget(maxOutputTokens: Int): Int

    /** Emits the whole text so far each time more arrives. Throws [AiException]. */
    fun stream(request: AiRequest): Flow<String>
}

suspend fun AiEngine.generate(request: AiRequest): String = stream(request).last()
