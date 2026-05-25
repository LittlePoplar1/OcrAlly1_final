package com.example.blindhelper.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.blindhelper.network.RetrofitClient
import com.example.blindhelper.utils.DebugHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class BaiduImageDescriptionEngine(private val context: Context) {

    companion object {
        private const val TAG = "BaiduImgDesc"
        // TODO: Replace with your actual API Key and Secret Key for Image Recognition
        // Note: Image Recognition might use the SAME application/keys as OCR if you enabled both services in one app.
        private const val API_KEY = "6DNhaGuMABFcaOqZ9AgWuG0D"
        private const val SECRET_KEY = "dado277BYyFA5NraJtu8rDSU3A1E4lHa"
        
        private var accessToken: String? = null
        private var tokenExpireTime: Long = 0
    }

    suspend fun describeImage(bitmap: Bitmap): String {
        return withContext(Dispatchers.IO) {
            try {
                if (API_KEY.contains("REPLACE") || SECRET_KEY.contains("REPLACE")) {
                    val msg = "API Key not configured"
                    DebugHelper.error(msg)
                    return@withContext "请先配置百度云 API Key"
                }

                val token = getValidToken()
                if (token.isEmpty()) {
                    val msg = "Failed to get access token"
                    DebugHelper.error(msg)
                    return@withContext "获取授权失败，请检查网络或密钥"
                }

                val imageBase64 = bitmapToBase64(bitmap)
                val response = RetrofitClient.instance.describeImage(
                    accessToken = token,
                    imageBase64 = imageBase64
                )

                if (response.errorCode != null && response.errorCode != 0) {
                    val msg = "Image Desc Error: ${response.errorCode} - ${response.errorMsg}"
                    DebugHelper.error(msg)
                    return@withContext when (response.errorCode) {
                        6 -> "请去百度云控制台领取免费测试额度 (通用物体和场景识别)"
                        17, 18 -> "今日识别次数已用完"
                        19 -> "请求过于频繁，请稍后再试"
                        100, 110, 111 -> "Token 失效，请检查密钥"
                        else -> "识别错误: ${response.errorMsg}"
                    }
                }

                // Parse result: Baidu returns a list of keywords with confidence scores
                // We will construct a sentence like: "画面中包含：蓝天，草地，树木"
                val results = response.result
                if (results.isNullOrEmpty()) {
                    return@withContext "未识别到具体内容"
                }

                // Filter low confidence results (e.g., score < 0.5) if needed, but for now take top 5
                val keywords = results.take(5).joinToString("，") { it.keyword }
                "画面中包含：$keywords"

            } catch (e: Exception) {
                DebugHelper.error("Exception during Baidu Image Desc", e)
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
            tokenExpireTime = System.currentTimeMillis() + (response.expiresIn * 1000L) - 86400000
            DebugHelper.log("Got new access token for Image Desc: $accessToken")
            return accessToken!!
        } catch (e: Exception) {
            DebugHelper.error("Failed to get token", e)
            return ""
        }
    }

    private fun bitmapToBase64(bitmap: Bitmap): String {
        val outputStream = ByteArrayOutputStream()
        // Compress to JPEG, 70% quality (image recognition tolerates lower quality)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 70, outputStream)
        val bytes = outputStream.toByteArray()
        return Base64.encodeToString(bytes, Base64.DEFAULT)
    }
}
