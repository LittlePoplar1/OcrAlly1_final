package com.example.ocrally1.llm

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.example.ocrally1.service.VoiceActionType
import com.example.ocrally1.network.RetrofitClient
import com.example.ocrally1.network.ZhipuContentPart
import com.example.ocrally1.network.ZhipuImageUrl
import com.example.ocrally1.network.ZhipuMessage
import com.example.ocrally1.network.ZhipuRequest
import com.example.ocrally1.utils.DebugHelper
import com.example.ocrally1.utils.TextCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException

class ZhipuEngine(private val context: Context) {

    data class VoiceIntentResult(
        val action: VoiceActionType,
        val reply: String? = null
    )

    companion object {
        private const val TAG = "ZhipuEngine"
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
                
                val truncatedText = if (pageText.length > 8000) pageText.take(8000) + "..." else pageText
                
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

                val request = ZhipuRequest(
                    messages = messages,
                    maxTokens = 400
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
                
                val cleanedContent = if (content != null && content is String) {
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

    suspend fun describeImage(bitmap: Bitmap): String {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE")) {
                    val msg = "Zhipu API Key not configured"
                    DebugHelper.error(msg)
                    return@withContext "请先配置智谱 AI API Key"
                }

                val imageBase64 = bitmapToBase64(bitmap)
                val prompt = """
                    这是一张手机屏幕截图。请用简洁、口语化的语言描述这个页面的主要功能和整体布局，重点说明页面上有哪些关键的文本和可交互的元素。
                    要求：
                    1. 语言简练，适合语音播报给视障用户听。
                    2. 不要罗列零散的词语，要形成连贯的句子。
                    3. 禁止使用任何Markdown符号。
                """.trimIndent()

                val contentList = listOf(
                    ZhipuContentPart(type = "text", text = prompt),
                    ZhipuContentPart(type = "image_url", imageUrl = ZhipuImageUrl(url = imageBase64))
                )

                val messages = listOf(ZhipuMessage(role = "user", content = contentList))

                val request = ZhipuRequest(
                    model = "glm-4v-flash", // Use multimodal model
                    messages = messages,
                    maxTokens = 300,
                    thinking = null // Disable thinking for multimodal model to speed up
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
                    return@withContext "图片描述失败: ${response.error.message}"
                }

                val content = response.choices?.firstOrNull()?.message?.content

                val cleanedContent = if (content != null && content is String) {
                    TextCleaner.cleanSummary(content)
                } else {
                    "未能生成图片描述"
                }

                cleanedContent

            } catch (e: Exception) {
                DebugHelper.error("Exception during Zhipu Image Desc", e)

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

    suspend fun understandVoiceCommand(command: String): VoiceIntentResult {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE")) {
                    return@withContext VoiceIntentResult(
                        action = VoiceActionType.UNKNOWN,
                        reply = "请先配置智谱 AI API Key"
                    )
                }

                if (command.isBlank()) {
                    return@withContext VoiceIntentResult(
                        action = VoiceActionType.UNKNOWN,
                        reply = "没听清指令"
                    )
                }

                val prompt = """
                    你是一个安卓视障助手的语音指令理解器。
                    你的任务是把用户说的话归类成一个 action，并给出一句简短中文回复。
                    只允许输出严格 JSON，不要输出解释、Markdown 或额外文字。

                    可选 action：
                    VOLUME_UP
                    VOLUME_DOWN
                    OCR
                    OCR_AND_SUMMARY
                    DESCRIPTION
                    SUMMARY
                    CLOSE
                    HELP
                    INTRO
                    UNKNOWN

                    规则：
                    1. 如果用户想让你朗读、读取、播报当前页面文字，归类为 OCR。
                    2. 如果用户想让你总结当前页面或内容，归类为 SUMMARY。
                    3. 如果用户同时表达“先识别/朗读，再总结”，归类为 OCR_AND_SUMMARY。
                    4. 如果用户想知道屏幕画面、图片、界面是什么，归类为 DESCRIPTION。
                    5. 如果用户想调节声音，归类为 VOLUME_UP 或 VOLUME_DOWN。
                    6. 如果用户在问你能做什么，归类为 HELP。
                    7. 如果用户在问你是谁，归类为 INTRO。
                    8. 如果无法判断，归类为 UNKNOWN。
                    9. reply 要简短自然，适合语音播报。

                    输出格式示例：
                    {"action":"SUMMARY","reply":"收到，正在总结页面"}

                    用户指令：
                    $command
                """.trimIndent()

                val messages = listOf(ZhipuMessage(role = "user", content = prompt))
                val request = ZhipuRequest(
                    messages = messages,
                    maxTokens = 120,
                    temperature = 0.1f,
                    topP = 0.1f,
                    thinking = null
                )

                val response = RetrofitClient.zhipuInstance.createChatCompletion(
                    authorization = "Bearer $API_KEY",
                    request = request
                )

                if (response.error != null) {
                    return@withContext VoiceIntentResult(
                        action = VoiceActionType.UNKNOWN,
                        reply = "理解指令失败: ${response.error.message}"
                    )
                }

                val content = response.choices?.firstOrNull()?.message?.content as? String
                parseVoiceIntentResult(content)
            } catch (e: Exception) {
                DebugHelper.error("Exception during Zhipu Voice Intent", e)
                val reply = when {
                    e is SocketTimeoutException -> "理解指令超时，请重试"
                    e is HttpException && e.code() == 401 -> "指令理解授权失败，请检查智谱密钥"
                    e is HttpException && e.code() == 429 -> "指令理解请求过多，请稍后再试"
                    else -> "理解指令失败，请重试"
                }
                VoiceIntentResult(
                    action = VoiceActionType.UNKNOWN,
                    reply = reply
                )
            }
        }
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val outputStream = ByteArrayOutputStream()
        
        var quality = 80
        var format = Bitmap.CompressFormat.JPEG
        
        bitmap.compress(format, quality, outputStream)
        
        while (outputStream.toByteArray().size > 4 * 1024 * 1024 && quality > 20) {
            outputStream.reset()
            quality -= 10
            bitmap.compress(format, quality, outputStream)
        }
        
        val base64String = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$base64String"
    }

    private fun parseVoiceIntentResult(content: String?): VoiceIntentResult {
        val raw = content?.trim().orEmpty()
        if (raw.isBlank()) {
            return VoiceIntentResult(
                action = VoiceActionType.UNKNOWN,
                reply = "没听清指令"
            )
        }

        val action = Regex(""""action"\s*:\s*"([A-Z_]+)"""")
            .find(raw)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()
        val reply = Regex(""""reply"\s*:\s*"([^"]*)"""")
            .find(raw)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()

        val resolvedAction = runCatching { VoiceActionType.valueOf(action) }
            .getOrDefault(VoiceActionType.UNKNOWN)

        return VoiceIntentResult(
            action = resolvedAction,
            reply = reply
        )
    }
}
