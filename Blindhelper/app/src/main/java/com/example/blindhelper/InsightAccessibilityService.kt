package com.example.blindhelper

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.widget.Toast
import com.example.blindhelper.llm.ZhipuEngine
import com.example.blindhelper.ocr.BaiduImageDescriptionEngine
import com.example.blindhelper.service.FloatingBallManager
import com.example.blindhelper.utils.AccessibilityUtils
import com.example.blindhelper.utils.DebugHelper
import com.example.blindhelper.utils.NetworkUtils
import kotlinx.coroutines.*
import java.util.Locale
import java.util.concurrent.Executors

class InsightAccessibilityService : AccessibilityService(), TextToSpeech.OnInitListener {

    companion object {
        private const val TAG = "InsightService"
    }

    private lateinit var tts: TextToSpeech
    private lateinit var ocrEngine: OcrEngine
    private lateinit var imageDescriptionEngine: BaiduImageDescriptionEngine
    private lateinit var zhipuEngine: ZhipuEngine
    private lateinit var floatingBallManager: FloatingBallManager
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.i(TAG, "Service connected")
        tts = TextToSpeech(this, this)
        ocrEngine = OcrEngine(this)
        imageDescriptionEngine = BaiduImageDescriptionEngine(this)
        zhipuEngine = ZhipuEngine(this) // Initialize Zhipu Engine instead of Ernie
        
        try {
            floatingBallManager = FloatingBallManager(this, this)
            
            Toast.makeText(this, "洞见服务已就绪，请使用屏幕上的悬浮球进行操作", Toast.LENGTH_LONG).show()
            serviceScope.launch {
                delay(1000)
                speak("洞见服务已开启，请使用屏幕上的悬浮球进行操作")
                floatingBallManager.showFloatingBall()
            }
        } catch (e: Exception) {
            DebugHelper.error("Error initializing floating ball", e)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.CHINA)
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                Log.e(TAG, "TTS Language not supported")
                Toast.makeText(this, "TTS不支持中文，请检查系统设置", Toast.LENGTH_LONG).show()
            }
        } else {
            Log.e(TAG, "TTS Initialization failed")
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // No-op
    }

    fun performOcrAction() {
        if (!NetworkUtils.isNetworkAvailable(this)) {
            speak("网络不可用，请检查网络设置")
            return
        }
        
        speak("正在识别文字...")
        floatingBallManager.setLoadingState(true)
        performActionWithScreenshot { bitmap ->
            val text = ocrEngine.recognizeText(bitmap)
            if (text.isNotBlank()) {
                Log.d(TAG, "Full Screen OCR Result: $text")
                speak("识别结果：$text")
            } else {
                speak("屏幕上未发现文字")
            }
        }
    }

    fun performDescriptionAction() {
        if (!NetworkUtils.isNetworkAvailable(this)) {
            speak("网络不可用，请检查网络设置")
            return
        }

        speak("正在描述屏幕...")
        floatingBallManager.setLoadingState(true)
        performActionWithScreenshot { bitmap ->
            val description = imageDescriptionEngine.describeImage(bitmap)
            Log.d(TAG, "Image Description Result: $description")
            speak(description)
        }
    }

    fun performPageSummaryAction() {
        if (!NetworkUtils.isNetworkAvailable(this)) {
            speak("网络不可用，请检查网络设置")
            return
        }

        speak("正在总结页面内容...")
        floatingBallManager.setLoadingState(true)

        serviceScope.launch {
            try {
                // 1. Get all text from accessibility tree
                val rootNode = rootInActiveWindow
                val pageText = AccessibilityUtils.getAllText(rootNode)
                
                if (pageText.isBlank()) {
                    speak("当前页面无法获取文字内容")
                    floatingBallManager.setLoadingState(false)
                    return@launch
                }
                
                Log.d(TAG, "Extracted Page Text (length=${pageText.length})")
                
                // 2. Send to Zhipu AI for summary
                val summary = zhipuEngine.summarizePageContent(pageText)
                Log.d(TAG, "Summary Result: $summary")
                
                // 3. Speak result
                speak("页面总结：$summary")
                
            } catch (e: Exception) {
                DebugHelper.error("Summary Action Error", e)
                speak("总结失败: ${e.message}")
            } finally {
                floatingBallManager.setLoadingState(false)
            }
        }
    }

    private fun performActionWithScreenshot(action: suspend (Bitmap) -> Unit) {
        serviceScope.launch {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    floatingBallManager.setVisible(false)
                    delay(250) 
                    
                    val screenshotResult = takeScreenshotMainDisplay()
                    floatingBallManager.setVisible(true)
                    
                    if (screenshotResult != null) {
                        try {
                            action(screenshotResult)
                        } catch (e: Exception) {
                            DebugHelper.error("AI Action Error", e)
                            speak("处理出错: ${e.message}")
                        } finally {
                            floatingBallManager.setLoadingState(false)
                        }
                    } else {
                        floatingBallManager.setLoadingState(false)
                        speak("无法获取屏幕截图，请检查权限")
                    }
                } else {
                    speak("系统版本过低，不支持全屏识别")
                    floatingBallManager.setLoadingState(false)
                }
            } catch (e: Exception) {
                DebugHelper.error("Global error in action flow", e)
                floatingBallManager.setVisible(true)
                floatingBallManager.setLoadingState(false)
                speak("发生未知错误: ${e.message}")
            }
        }
    }

    private suspend fun takeScreenshotMainDisplay(): Bitmap? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                takeScreenshot(
                    android.view.Display.DEFAULT_DISPLAY,
                    Executors.newSingleThreadExecutor(),
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            try {
                                val bitmap = Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )
                                val softwareBitmap = bitmap?.copy(Bitmap.Config.ARGB_8888, false)
                                screenshot.hardwareBuffer.close()
                                
                                if (softwareBitmap != null) {
                                    cont.resume(softwareBitmap) { }
                                } else {
                                    DebugHelper.error("Screenshot bitmap is null")
                                    cont.resume(null) { }
                                }
                            } catch (e: Exception) {
                                DebugHelper.error("Error processing screenshot", e)
                                cont.resume(null) { }
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            val errorMsg = when (errorCode) {
                                ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> "无障碍权限不足"
                                else -> "截图失败代码 $errorCode"
                            }
                            DebugHelper.error("Screenshot failed: $errorMsg")
                            cont.resume(null) { }
                        }
                    }
                )
            } catch (e: Exception) {
                DebugHelper.error("Exception calling takeScreenshot", e)
                cont.resume(null) { }
            }
        } else {
            cont.resume(null) { }
        }
    }

    private fun speak(text: String) {
        if (::tts.isInitialized) {
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "InsightId")
        }
    }

    override fun onInterrupt() {
        Log.w(TAG, "Service interrupted")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
        if (::floatingBallManager.isInitialized) {
            floatingBallManager.removeFloatingBall()
        }
        serviceScope.cancel()
    }
}
