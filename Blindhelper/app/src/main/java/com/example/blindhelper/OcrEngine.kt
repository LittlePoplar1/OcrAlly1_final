package com.example.blindhelper

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.blindhelper.ocr.BaiduOcrEngine
import kotlinx.coroutines.withTimeout

class OcrEngine(private val context: Context) {

    private val baiduOcrEngine = BaiduOcrEngine(context)

    suspend fun recognizeText(bitmap: Bitmap): String {
        Log.d(TAG, "Attempting Baidu OCR...")
        return try {
            // Set a timeout for Baidu OCR (e.g., 10 seconds)
            val baiduResult = withTimeout(10000L) {
                baiduOcrEngine.recognizeText(bitmap)
            }
            
            if (baiduResult.isNotBlank()) {
                Log.d(TAG, "Baidu OCR Success")
                baiduResult
            } else {
                Log.w(TAG, "Baidu OCR returned empty result")
                "未识别到文字"
            }
        } catch (e: Exception) {
            Log.e(TAG, "Baidu OCR failed or timed out", e)
            "识别失败: ${e.message}"
        }
    }

    companion object {
        private const val TAG = "OcrEngine"
    }
}
