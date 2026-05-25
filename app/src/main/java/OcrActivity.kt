package com.example.ocrally1
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.util.Log
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.ocrally1.databinding.ActivityOcrBinding
import com.example.ocrally1.network.BaiduOcrClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.util.*
class OcrActivity : AppCompatActivity(), TextToSpeech.OnInitListener {
    private lateinit var binding: ActivityOcrBinding
    private lateinit var tts: TextToSpeech
    private var ttsInitialized = false
    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            Log.d("OcrActivity", "图片选择器回调，返回的URI是: $uri")
            uri?.let {
                Log.d("OcrActivity", "URI不为空，准备显示图片并开始识别。")
                binding.ivScreenshot.setImageURI(it)
                lifecycleScope.launch {
                    performOcr(it)
                }
            } ?: run {
                Log.d("OcrActivity", "用户取消了选择，URI为空。")
            }
        }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityOcrBinding.inflate(layoutInflater)
        setContentView(binding.root)
        tts = TextToSpeech(this, this)
        binding.btnSelectImage.setOnClickListener {
            Log.d("OcrActivity", "点击了【选择图片】按钮！")
            pickImageLauncher.launch("image/*")
        }
        binding.btnReadText.setOnClickListener {
            speakResult()
        }
    }
    private suspend fun performOcr(imageUri: Uri) {
        Log.d("OcrActivity", "进入performOcr函数。")
        updateUI(getString(R.string.ocr_ready), isLoading = true, enableRead = false)
        try {
            // 1. 【关键改动】使用更安全的方式读取图片
            Log.d("OcrActivity", "步骤1: 开始读取图片。")
            val bitmap = withContext(Dispatchers.IO) {
                contentResolver.openInputStream(imageUri)?.use { stream: InputStream ->
                    BitmapFactory.decodeStream(stream)
                } ?: throw IOException("无法打开图片URI: $imageUri")
            }
            Log.d("OcrActivity", "步骤1: 图片读取成功。")
            // 2. 获取Token
            Log.d("OcrActivity", "步骤2: 开始获取Token。")
            updateUI("正在获取访问令牌...", isLoading = true, enableRead = false)
            val accessToken = BaiduOcrClient.getAccessToken()
            if (accessToken == null) {
                val errorMsg = "获取API访问令牌失败！\n请检查网络或local.properties中的密钥配置。"
                Log.e("OcrActivity", errorMsg)
                updateUI(errorMsg, isLoading = false, enableRead = false)
                Toast.makeText(this@OcrActivity, errorMsg, Toast.LENGTH_LONG).show()
                return
            }
            Log.d("OcrActivity", "步骤2: Token获取成功。")
            // 3. 识别图片
            Log.d("OcrActivity", "步骤3: 开始发送OCR请求。")
            updateUI("正在识别文字，请稍候...", isLoading = true, enableRead = false)
            val recognizedText = BaiduOcrClient.recognizeText(bitmap, accessToken)
            Log.d("OcrActivity", "步骤3: OCR请求完成。结果: $recognizedText")
            if (recognizedText.isNullOrBlank()) {
                updateUI(getString(R.string.ocr_no_text_found), isLoading = false, enableRead = false)
            } else {
                updateUI(recognizedText, isLoading = false, enableRead = true)
            }
        } catch (e: IOException) {
            Log.e("OcrActivity", "图片读取或网络IO错误", e)
            val errorMsg = "操作失败: ${e.message}"
            updateUI(errorMsg, isLoading = false, enableRead = false)
            Toast.makeText(this@OcrActivity, errorMsg, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Log.e("OcrActivity", "发生未知错误", e)
            val errorMsg = "发生未知错误: ${e.message}"
            updateUI(errorMsg, isLoading = false, enableRead = false)
            Toast.makeText(this@OcrActivity, errorMsg, Toast.LENGTH_LONG).show()
        }
    }
    private suspend fun updateUI(result: String, isLoading: Boolean, enableRead: Boolean) {
        withContext(Dispatchers.Main) {
            binding.pbLoading.visibility = if (isLoading) android.view.View.VISIBLE else android.view.View.GONE
            binding.tvOcrResult.text = result
            binding.btnReadText.isEnabled = !isLoading && enableRead
        }
    }
    private fun speakResult() {
        val textToSpeak = binding.tvOcrResult.text.toString()
        if (ttsInitialized && textToSpeak.isNotBlank() && textToSpeak != getString(R.string.ocr_result_hint)) {
            tts.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, null)
        } else {
            Toast.makeText(this, getString(R.string.ocr_read_failed), Toast.LENGTH_SHORT).show()
        }
    }
    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.CHINA)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.language = Locale.US
            }
            ttsInitialized = true
        } else {
            Log.e("OcrActivity", "TTS Initialization failed.")
        }
    }
    override fun onDestroy() {
        super.onDestroy()
        tts.shutdown()
    }
}