package com.example.blindhelper.llm

import android.content.Context
import com.example.blindhelper.network.RetrofitClient
import com.example.blindhelper.network.ZhipuMessage
import com.example.blindhelper.network.ZhipuRequest
import com.example.blindhelper.utils.DebugHelper
import com.example.blindhelper.utils.TextCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.net.SocketTimeoutException

class ZhipuEngine(private val context: Context) {

    companion object {
        private const val TAG = "ZhipuEngine"
        // TODO: Replace with your actual Zhipu AI API Key
        // Example format: "YOUR_API_KEY" (usually 32 chars + . + secret)
        private const val API_KEY = "a714e5cfe4184536aec2ffee17e043d8.fzeGKPnEVphHFb4w"
    }

    suspend fun summarizePageContent(pageText: String): String {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE")) {
                    val msg = "Zhipu API Key not configured"
                    DebugHelper.error(msg)
                    return@withContext "请先配置智谱 AI API Key"
                }

                if (pageText.isBlank()) {
                    return@withContext "当前页面没有可读取的文字内容"
                }
                
                // Optimize speed: Reduce input context further
                // 8k chars is usually plenty for a mobile screen summary and significantly faster
                val truncatedText = if (pageText.length > 8000) pageText.take(8000) + "..." else pageText
                
                // Refined Prompt: Explicitly forbid markdown symbols like *, #, - to ensure TTS reads naturally
                val prompt = """
                    请总结以下页面内容。
                    要求：
                    1. 用一句简短的话概括核心内容。
                    2. 列出3个关键点。
                    3. 禁止使用任何Markdown符号（如星号*、井号#、短横线-等）。
                    4. 禁止使用序号（如1. 2.），直接用逗号或自然分段。
                    5. 语言要口语化，适合语音播报。
                    
                    内容如下：
                    $truncatedText
                """.trimIndent()
                
                val messages = listOf(ZhipuMessage(role = "user", content = prompt))

                // Optimize speed: Limit max output tokens (summary shouldn't be long)
                val request = ZhipuRequest(
                    messages = messages,
                    maxTokens = 400 // Limit generation length for speed
                )
                
                val authorization = "Bearer $API_KEY"
                
                DebugHelper.log("Calling Zhipu AI with model: ${request.model}")
                
                val response = RetrofitClient.zhipuInstance.createChatCompletion(
                    authorization = authorization,
                    request = request
                )

                if (response.error != null) {
                    val errorMsg = "Zhipu Error: ${response.error.code} - ${response.error.message}"
                    DebugHelper.error(errorMsg)
                    return@withContext "总结失败: ${response.error.message}"
                }

                val content = response.choices?.firstOrNull()?.message?.content
                
                // Post-process: Force clean any markdown that slipped through
                val cleanedContent = if (content != null) {
                    TextCleaner.cleanSummary(content)
                } else {
                    "未能生成总结"
                }
                
                cleanedContent

            } catch (e: Exception) {
                DebugHelper.error("Exception during Zhipu Summary", e)
                
                if (e is SocketTimeoutException) {
                    return@withContext "请求超时，请检查网络或稍后再试"
                }
                
                if (e is HttpException) {
                     val code = e.code()
                     if (code == 401) {
                         return@withContext "授权失败 (401)：请检查智谱 API Key 是否正确"
                     } else if (code == 429) {
                         return@withContext "请求过多 (429)：请稍后再试"
                     }
                }
                
                "发生未知错误: ${e.message}"
            }
        }
    }
}
