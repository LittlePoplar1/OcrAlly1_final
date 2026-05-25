package com.example.ocrally1.network
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.example.ocrally1.BuildConfig
import com.google.gson.Gson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.InputStream
// 定义数据类用于解析JSON响应
data class BaiduTokenResponse(val access_token: String?)
data class BaiduOcrResponse(val words_result: List<WordBlock>?)
data class WordBlock(val words: String)
// 【关键】专门用于解析API错误的数据类
data class BaiduErrorResponse(val error_code: String?, val error_msg: String?)
object BaiduOcrClient {
    private const val TOKEN_URL = "https://aip.baidubce.com/oauth/2.0/token"
    private const val OCR_URL = "https://aip.baidubce.com/rest/2.0/ocr/v1/accurate_basic"
    private val client = OkHttpClient()
    private val gson = Gson()
    suspend fun getAccessToken(): String? = withContext(Dispatchers.IO) {
        // ... (getAccessToken函数保持不变，它已经是成功的)
        val formBody = FormBody.Builder()
            .add("grant_type", "client_credentials")
            .add("client_id", BuildConfig.BAIDU_API_KEY)
            .add("client_secret", BuildConfig.BAIDU_SECRET_KEY)
            .build()
        val request = Request.Builder()
            .url(TOKEN_URL)
            .post(formBody)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body?.string() ?: return@use null
                Log.d("BaiduOcrClient", "Token Response: $responseBody")
                if (!response.isSuccessful) {
                    Log.e("BaiduOcrClient", "Token request failed: ${response.code} $responseBody")
                    return@use null
                }
                val tokenResponse = gson.fromJson(responseBody, BaiduTokenResponse::class.java)
                tokenResponse.access_token
            }
        } catch (e: Exception) {
            Log.e("BaiduOcrClient", "Exception during token request", e)
            null
        }
    }
    suspend fun recognizeText(bitmap: Bitmap, accessToken: String): String? = withContext(Dispatchers.IO) {
        val compressedBitmap = compressBitmap(bitmap, 1024)
        val imageBase64 = bitmapToBase64(compressedBitmap)
        val formBody = FormBody.Builder()
            .add("image", imageBase64)
            .build()
        val urlWithToken = "$OCR_URL?access_token=$accessToken"
        val request = Request.Builder()
            .url(urlWithToken)
            .post(formBody)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val responseBody = response.body?.string() ?: return@use null
                // 【关键】打印从百度收到的原始响应，这是我们诊断的唯一依据
                Log.d("BaiduOcrClient", "OCR Raw Response Body: $responseBody")
                if (!response.isSuccessful) {
                    Log.e("BaiduOcrClient", "OCR request failed: ${response.code} $responseBody")
                    return@use null
                }
                // 首先尝试解析错误响应
                val errorResponse = gson.fromJson(responseBody, BaiduErrorResponse::class.java)
                if (errorResponse?.error_code != null) {
                    Log.e("BaiduOcrClient", "API Error: ${errorResponse.error_code} - ${errorResponse.error_msg}")
                    return@use null
                }
                // 如果没有错误，再解析成功响应
                val ocrResponse = gson.fromJson(responseBody, BaiduOcrResponse::class.java)
                if (ocrResponse.words_result.isNullOrEmpty()) {
                    Log.d("BaiduOcrClient", "API returned success, but no text found.")
                    null
                } else {
                    ocrResponse.words_result.joinToString("\n") { it.words }
                }
            }
        } catch (e: Exception) {
            Log.e("BaiduOcrClient", "Exception during OCR request", e)
            null
        }
    }
    private fun compressBitmap(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val ratio = maxWidth.toFloat() / bitmap.width
        val newHeight = (bitmap.height * ratio).toInt()
        return Bitmap.createScaledBitmap(bitmap, maxWidth, newHeight, true)
    }
    private fun bitmapToBase64(bitmap: Bitmap): String {
        val byteArrayOutputStream = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, byteArrayOutputStream)
        return Base64.encodeToString(byteArrayOutputStream.toByteArray(), Base64.DEFAULT)
    }
}