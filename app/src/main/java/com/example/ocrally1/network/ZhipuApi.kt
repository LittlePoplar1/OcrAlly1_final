package com.example.ocrally1.network

import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

interface ZhipuApi {

    @POST("api/paas/v4/chat/completions")
    suspend fun createChatCompletion(
        @Header("Authorization") authorization: String,
        @Body request: ZhipuRequest
    ): ZhipuResponse
}

data class ZhipuRequest(
    @SerializedName("model") val model: String = "glm-4-flash",
    @SerializedName("messages") val messages: List<ZhipuMessage>,
    @SerializedName("stream") val stream: Boolean = false,
    @SerializedName("temperature") val temperature: Float = 0.95f,
    @SerializedName("top_p") val topP: Float = 0.7f,
    @SerializedName("max_tokens") val maxTokens: Int = 4096,
    @SerializedName("thinking") val thinking: ZhipuThinking? = null
)

data class ZhipuThinking(
    @SerializedName("type") val type: String = "enabled"
)

data class ZhipuMessage(
    @SerializedName("role") val role: String,
    @SerializedName("content") val content: Any // Can be String or List<ZhipuContentPart>
)

data class ZhipuContentPart(
    @SerializedName("type") val type: String, // "text" or "image_url"
    @SerializedName("text") val text: String? = null,
    @SerializedName("image_url") val imageUrl: ZhipuImageUrl? = null
)

data class ZhipuImageUrl(
    @SerializedName("url") val url: String
)

data class ZhipuResponse(
    @SerializedName("choices") val choices: List<ZhipuChoice>?,
    @SerializedName("error") val error: ZhipuError?
)

data class ZhipuChoice(
    @SerializedName("message") val message: ZhipuMessage,
    @SerializedName("finish_reason") val finishReason: String?
)

data class ZhipuError(
    @SerializedName("message") val message: String,
    @SerializedName("code") val code: String?
)