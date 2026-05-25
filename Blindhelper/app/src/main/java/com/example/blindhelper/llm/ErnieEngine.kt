package com.example.blindhelper.llm

import android.content.Context
import android.util.Log
import com.example.blindhelper.network.ChatMessage
import com.example.blindhelper.network.ChatRequest
import com.example.blindhelper.network.OpenAIRequest
import com.example.blindhelper.network.RetrofitClient
import com.example.blindhelper.utils.DebugHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.SocketTimeoutException

class ErnieEngine(private val context: Context) {

    companion object {
        private const val TAG = "ErnieEngine"
        // TODO: Replace with your actual API Key and Secret Key for Wenxin Workshop (Ernie Bot)
        // If you are using AppBuilder Key (starts with "bce-v3/"), put it in API_KEY and leave SECRET_KEY empty or same.
        private const val API_KEY = "bce-v3/ALTAK-hkb30MOqjQDt0UcjeQUZ8/6d30955079cac16e1cec5858e83e786bd5d78cc0"
        private const val SECRET_KEY = ""
        
        private var accessToken: String? = null
        private var tokenExpireTime: Long = 0
    }

    suspend fun summarizePageContent(pageText: String): String {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE")) {
                    val msg = "Wenxin API Key not configured"
                    DebugHelper.error(msg)
                    return@withContext "请先配置百度文心一言 API Key"
                }
                
                // Trim key to remove any accidental spaces or newlines
                val trimmedKey = API_KEY.trim()

                if (pageText.isBlank()) {
                    return@withContext "当前页面没有可读取的文字内容"
                }
                
                // Truncate text if too long to avoid token limit issues
                val truncatedText = if (pageText.length > 6000) pageText.take(6000) + "..." else pageText
                val prompt = "请简要总结以下页面内容的重点信息，用一句话概括，并在之后列出3个关键点。内容如下：\n$truncatedText"
                val messages = listOf(ChatMessage(role = "user", content = prompt))

                // Check if API_KEY is an AppBuilder Key (starts with "bce-v3/")
                if (trimmedKey.startsWith("bce-v3/")) {
                    DebugHelper.log("Using AppBuilder API (OpenAI Compatible) with key prefix: ${trimmedKey.take(10)}...")
                    return@withContext callAppBuilderApi(messages, trimmedKey)
                } else {
                    DebugHelper.log("Using ModelBuilder API (AK/SK)")
                    // Deprecated: ModelBuilder logic kept for backward compatibility if needed, 
                    // but current focus is on AppBuilder per user request.
                    return@withContext callModelBuilderApi(messages)
                }

            } catch (e: Exception) {
                DebugHelper.error("Exception during Ernie Summary", e)
                
                if (e is SocketTimeoutException) {
                    return@withContext "请求超时，请检查网络或稍后再试"
                }
                
                if (e is HttpException) {
                     val code = e.code()
                     if (code == 401) {
                         return@withContext "授权失败 (401)：请检查文心一言 API Key 是否正确"
                     } else if (code == 404) {
                         return@withContext "请求失败 (404)：接口地址错误或服务不可用"
                     }
                }
                
                "发生未知错误: ${e.message}"
            }
        }
    }
    
    // Call via OpenAI Compatible Interface (for AppBuilder Keys)
    private suspend fun callAppBuilderApi(messages: List<ChatMessage>, apiKey: String): String {
        try {
            // Reverted to "ernie-5.0-thinking-preview" to match AppBuilder Key permissions
            val request = OpenAIRequest(
                model = "ernie-5.0-thinking-preview", 
                messages = messages,
                stream = false
            )
            val authorization = "Bearer $apiKey"
            
            DebugHelper.log("Sending Authorization: Bearer ${apiKey.take(10)}...")
            
            val response = RetrofitClient.instance.chatCompletionOpenAI(
                authorization = authorization,
                request = request
            )
            
            if (response.error != null) {
                val errorMsg = "AppBuilder Error: ${response.error.code} - ${response.error.message}"
                DebugHelper.error(errorMsg)
                
                return when (response.error.code) {
                    "invalid_api_key" -> "API Key 无效，请检查"
                    "permission_denied" -> "无权限访问，请检查应用配置"
                    else -> "总结失败: ${response.error.message}"
                }
            }
            
            val content = response.choices?.firstOrNull()?.message?.content
            return content ?: "未能生成总结"
            
        } catch (e: Exception) {
            DebugHelper.error("Exception calling AppBuilder API: ${e.message}", e)
            throw e
        }
    }

    // Call via ModelBuilder Interface (for AK/SK)
    private suspend fun callModelBuilderApi(messages: List<ChatMessage>): String {
        val token = getValidToken()
        if (token.isEmpty()) {
            val msg = "Failed to get access token for Ernie"
            DebugHelper.error(msg)
            return "获取授权失败，请检查网络或密钥"
        }
        
        val request = ChatRequest(messages = messages)
        val response = RetrofitClient.instance.chatCompletion(
            accessToken = token,
            request = request
        )

        if (response.errorCode != null && response.errorCode != 0) {
            val msg = "Ernie Error: ${response.errorCode} - ${response.errorMsg}"
            DebugHelper.error(msg)
            return when (response.errorCode) {
                6 -> "无权限访问该资源，请检查是否开通了文心一言服务"
                17, 18 -> "今日调用次数已用完"
                110, 111 -> "Token 失效"
                else -> "总结失败: ${response.errorMsg}"
            }
        }

        return response.result ?: "未能生成总结"
    }

    private suspend fun getValidToken(): String {
        if (accessToken != null && System.currentTimeMillis() < tokenExpireTime) {
            return accessToken!!
        }

        try {
            val response = RetrofitClient.instance.getAccessToken(
                clientId = API_KEY,
                clientSecret = SECRET_KEY
            )
            accessToken = response.accessToken
            tokenExpireTime = System.currentTimeMillis() + (response.expiresIn * 1000L) - 86400000
            DebugHelper.log("Got new access token for Ernie: $accessToken")
            return accessToken!!
        } catch (e: Exception) {
            DebugHelper.error("Failed to get token for Ernie", e)
            return ""
        }
    }
}
