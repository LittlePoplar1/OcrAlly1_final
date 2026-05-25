package com.example.blindhelper.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.blindhelper.network.RetrofitClient
import com.example.blindhelper.utils.DebugHelper
import com.example.blindhelper.utils.TextCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class BaiduOcrEngine(private val context: Context) {

    companion object {
        private const val TAG = "BaiduOcrEngine"
        // TODO: Replace with your actual API Key and Secret Key from Baidu AI Cloud (OCR)
        // OCR Service typically uses AK/SK (ModelBuilder style), NOT AppBuilder Key.
        // If you only have AppBuilder Key, you might need to create a separate application for OCR in Baidu Console.
        // Or check if AppBuilder Key can be used for OCR (usually not directly via this API).
        // Restoring placeholders to prompt user to enter correct OCR keys.
        private const val API_KEY = "J6xkNTsys6ZxJyazZZAvuii9"
        private const val SECRET_KEY = "BFnD7ETsaRJI8ErGZVPhQ6W6PZt0BeKL"
        
        private var accessToken: String? = null
        private var tokenExpireTime: Long = 0
    }

    suspend fun recognizeText(bitmap: Bitmap): String {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE") || SECRET_KEY.contains("REPLACE")) {
                    val msg = "OCR API Key not configured"
                    DebugHelper.error(msg)
                    return@withContext "请先配置百度云 OCR API Key"
                }

                val token = getValidToken()
                if (token.isEmpty()) {
                    val msg = "Failed to get access token for OCR"
                    DebugHelper.error(msg)
                    return@withContext "获取授权失败，请检查网络或密钥"
                }

                val imageBase64 = bitmapToBase64(bitmap)
                val response = RetrofitClient.instance.recognizeText(
                    accessToken = token,
                    imageBase64 = imageBase64
                )

                if (response.errorCode != null && response.errorCode != 0) {
                    val msg = "OCR Error: ${response.errorCode} - ${response.errorMsg}"
                    DebugHelper.error(msg)
                    
                    return@withContext when (response.errorCode) {
                        6 -> "请去百度云控制台领取免费测试额度 (通用文字识别)"
                        17, 18 -> "今日识别次数已用完"
                        19 -> "请求过于频繁，请稍后再试"
                        100, 110, 111 -> "Token 失效，请检查密钥"
                        else -> "识别错误: ${response.errorMsg}"
                    }
                }

                val sb = StringBuilder()
                response.wordsResult?.forEach { 
                    sb.append(it.words).append("\n")
                }
                
                // Use TextCleaner to filter out noise (time, battery, etc.)
                val rawResult = sb.toString()
                val cleanedResult = TextCleaner.cleanOcrResult(rawResult)
                
                if (cleanedResult.isBlank()) "未识别到有效文字" else cleanedResult

            } catch (e: Exception) {
                DebugHelper.error("Exception during Baidu OCR", e)
                val errorMsg = when (e) {
                    is UnknownHostException -> "网络错误：无法连接服务器 (DNS解析失败)"
                    is SSLHandshakeException -> "网络错误：SSL证书验证失败"
                    else -> "发生未知错误: ${e.message}"
                }
                errorMsg
            }
        }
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
            // Refresh token 1 day before expiration just to be safe (expires_in is in seconds)
            tokenExpireTime = System.currentTimeMillis() + (response.expiresIn * 1000L) - 86400000
            DebugHelper.log("Got new access token for OCR: $accessToken")
            return accessToken!!
        } catch (e: Exception) {
            DebugHelper.error("Failed to get token for OCR", e)
            return ""
        }
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val outputStream = ByteArrayOutputStream()
        // Compress to JPEG, 80% quality
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, outputStream)
        val bytes = outputStream.toByteArray()
        return Base64.encodeToString(bytes, Base64.DEFAULT)
    }
}
