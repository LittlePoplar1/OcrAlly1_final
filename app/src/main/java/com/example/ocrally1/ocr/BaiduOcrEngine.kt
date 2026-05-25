package com.example.ocrally1.ocr

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.ocrally1.network.RetrofitClient
import com.example.ocrally1.utils.DebugHelper
import com.example.ocrally1.utils.TextCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException

class BaiduOcrEngine(private val context: Context) {

    companion object {
        private const val TAG = "BaiduOcrEngine"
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

                val croppedBitmap = cropStatusBar(bitmap)
                val imageBase64 = bitmapToBase64(croppedBitmap)
                // If the user wants to avoid status bar, we can try to crop the top 5-8% of the image
                // But it's safer to just do text filtering. However, let's add a crop option if needed.
                // For now, we will rely on an enhanced TextCleaner.
                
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
        
        var quality = 80
        var format = Bitmap.CompressFormat.JPEG
        
        bitmap.compress(format, quality, outputStream)
        
        while (outputStream.toByteArray().size > 4 * 1024 * 1024 && quality > 20) {
            outputStream.reset()
            quality -= 10
            bitmap.compress(format, quality, outputStream)
        }
        
        val base64String = Base64.encodeToString(outputStream.toByteArray(), Base64.NO_WRAP)
        return base64String
    }

    private fun cropStatusBar(bitmap: Bitmap): Bitmap {
        // 假设状态栏高度占屏幕高度的比例大约为 4% ~ 5%
        // 为了安全起见，我们裁剪掉顶部的 5% 高度
        val cropHeightRatio = 0.05f
        val startY = (bitmap.height * cropHeightRatio).toInt()
        val remainingHeight = bitmap.height - startY
        
        return try {
            Bitmap.createBitmap(bitmap, 0, startY, bitmap.width, remainingHeight)
        } catch (e: Exception) {
            DebugHelper.error("Failed to crop status bar", e)
            bitmap // 如果裁剪失败，返回原图
        }
    }
}