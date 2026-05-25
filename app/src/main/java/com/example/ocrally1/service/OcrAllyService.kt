package com.example.ocrally1.service

import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.example.ocrally1.MainActivity
import com.example.ocrally1.R
import com.example.ocrally1.view.HighlightView
import com.example.ocrally1.model.SpeakableItem
import com.example.ocrally1.traversal.TreeTraverser
import com.example.ocrally1.filter.VisibilityFilter
import com.example.ocrally1.filter.ImportanceFilter
import com.example.ocrally1.filter.SystemUIFilter
import com.example.ocrally1.interpretation.NodeInterpreter
import com.example.ocrally1.sorting.NodeSorter
import com.example.ocrally1.OcrEngine
import com.example.ocrally1.ocr.BaiduImageDescriptionEngine
import com.example.ocrally1.llm.ZhipuEngine
import com.example.ocrally1.utils.NetworkUtils
import com.example.ocrally1.utils.AccessibilityUtils
import com.example.ocrally1.utils.DebugHelper
import kotlinx.coroutines.*
import java.util.*

/**
 * OcrA11y 无障碍服务 (稳定重构版)
 * 核心策略：简化事件处理，确保页面切换和手动导航的稳定性和可预测性。
 */
class OcrA11yService : AccessibilityService(), TextToSpeech.OnInitListener {

    // --- 状态管理 ---
    private var speakableItems: List<SpeakableItem> = emptyList()
    private var currentFocusIndex: Int = -1
    private var isAnalyzing = false
    private var lastAnalysisTime = 0L
    private val ANALYSIS_DEBOUNCE_DELAY_MS = 1000L // 增加防抖时间，避免频繁刷新

    // 定时刷新机制
    private var periodicRefreshJob: Job? = null
    private val PERIODIC_REFRESH_INTERVAL_MS = 3000L // 3秒固定刷新

    // 用于恢复焦点的状态
    private var lastFocusedItemText: String? = null
    private var lastFocusedItemBounds: Rect? = null
    private var lastScreenSignature: List<String> = emptyList()
    private var lastWindowId: Int = -1

    // --- 核心组件 ---
    private lateinit var tts: TextToSpeech
    private var ttsInitialized = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastPackageName: String? = null // 用于辅助判断是否切换了App
    
    // --- AI引擎组件 ---
    private lateinit var ocrEngine: OcrEngine
    private lateinit var imageDescriptionEngine: BaiduImageDescriptionEngine
    private lateinit var zhipuEngine: ZhipuEngine
    private lateinit var floatingBallManager: FloatingBallManager
    private val serviceScope = CoroutineScope(Dispatchers.Main + Job())

    // --- 语音助手组件 ---
    private var voiceAssistantManager: VoiceAssistantManager? = null

    // --- 覆盖层相关 ---
    private lateinit var windowManager: WindowManager
    private var overlayView: View? = null
    private var highlightView: HighlightView? = null
    private val highlightLayoutParams = WindowManager.LayoutParams(
        0, 0,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        },
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.START
    }

    // --- AccessibilityService 生命周期 ---
    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d("OcrA11yService", "Service connected. Initializing components.")
        initializeTts()
        createNotificationChannel()
        updateNotification()
        setupOverlayWindows()
        
        // 初始化AI引擎
        ocrEngine = OcrEngine(this)
        imageDescriptionEngine = BaiduImageDescriptionEngine(this)
        zhipuEngine = ZhipuEngine(this)
        
        try {
            floatingBallManager = FloatingBallManager(this, this)
            Toast.makeText(this, getString(R.string.service_ready), Toast.LENGTH_LONG).show()
            serviceScope.launch {
                delay(1000)
                speak("视障助手已开启，您可以点击悬浮球或呼叫小光小光来操作")
                floatingBallManager.showFloatingBall()
            }
            startPeriodicRefresh()
            initVoiceAssistant()
        } catch (e: Exception) {
            DebugHelper.error("Error initializing floating ball", e)
        }
    }
    
    private fun initVoiceAssistant() {
        voiceAssistantManager = VoiceAssistantManager(this, object : VoiceAssistantManager.VoiceActionCallback {
            override fun onPerformOcr() {
                mainHandler.post { performOcrAction() }
            }

            override fun onPerformDescription() {
                mainHandler.post { performDescriptionAction() }
            }

            override fun onPerformSummary() {
                mainHandler.post { performPageSummaryAction() }
            }

            override fun onPerformOcrAndSummary() {
                mainHandler.post { performOcrAndSummaryAction() }
            }

            override fun onCloseAssistant() {
                mainHandler.post { disableSelf() }
            }

            override fun onSpeak(text: String) {
                mainHandler.post { speak(text, interrupt = true) }
            }
        })
        
        // Initialization done, we only start listening when user long-presses the button
    }

    private fun startPeriodicRefresh() {
        periodicRefreshJob?.cancel()
        periodicRefreshJob = serviceScope.launch {
            while (isActive) {
                delay(PERIODIC_REFRESH_INTERVAL_MS)
                
                // 移除“如果正在说话就不刷新”的限制，允许后台默默刷新数据模型
                // 但为了性能，如果正在执行分析，则跳过这次定时器
                if (!isAnalyzing) {
                    val rootNode = rootInActiveWindow
                    if (rootNode != null) {
                        Log.d("OcrA11yService", "Triggering periodic 3s background refresh.")
                        isAnalyzing = true
                        // 后台刷新永远不当做“新页面”，防止强行打断或重置到开头
                        runAnalysisPipeline(rootNode, isNewScreen = false)
                    }
                }
            }
        }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.d("OcrA11yService", "Service unbinding. Shutting down.")
        removeOverlayWindows()
        releaseItems()
        releaseTts()
        
        // 清理AI引擎和语音组件
        if (::floatingBallManager.isInitialized) {
            floatingBallManager.removeFloatingBall()
        }
        voiceAssistantManager?.release()
        periodicRefreshJob?.cancel()
        serviceScope.cancel()
        
        return super.onUnbind(intent)
    }

    // --- 事件与回调 ---
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val currentTime = System.currentTimeMillis()
        if (currentTime - lastAnalysisTime < ANALYSIS_DEBOUNCE_DELAY_MS) return

        val isWindowStateChange = event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val isContentChange = event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        val isWindowIdChange = lastWindowId != -1 && event.windowId != lastWindowId

        // 判断是否是新页面 (窗口变化 或 包名变化)
        val isNewScreen = isWindowStateChange ||
            isWindowIdChange ||
            (event.packageName != null && event.packageName.toString() != lastPackageName)

        if (isWindowStateChange || isContentChange) {
            // 移除“正在阅读就不刷新”的限制。现在允许在阅读时也进行后台数据刷新。
            // 只要不是新页面，就不会打断当前的阅读。
            
            // 如果是新页面（比如打开了新应用、弹出了对话框、切换了Activity），立即中断当前的语音播报
            if (isNewScreen && tts.isSpeaking) {
                tts.stop()
            }

            if (!isAnalyzing) {
                Log.d("OcrA11yService", "Relevant event received: ${event.eventType}. Is New Screen: $isNewScreen. Triggering pipeline analysis.")
                isAnalyzing = true
                mainHandler.postDelayed({
                    runAnalysisPipeline(rootInActiveWindow, isNewScreen)
                }, 500) // 延迟500ms，等待页面稳定
            }
        }
    }

    override fun onInterrupt() {
        if (this::tts.isInitialized) tts.stop()
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts.setLanguage(Locale.getDefault())
            if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.language = Locale.US
            }
            ttsInitialized = true
            Log.d("OcrA11yService", "TTS Initialized successfully.")
        } else {
            Log.e("OcrA11yService", "TTS Initialization failed.")
        }
    }

    // --- 核心逻辑：流水线分析 ---
    private fun runAnalysisPipeline(rootNode: AccessibilityNodeInfo?, isNewScreen: Boolean) {
        releaseItems()

        val allNodes = TreeTraverser.getAllNodes(rootNode)
        val filters = listOf(VisibilityFilter, ImportanceFilter, SystemUIFilter)
        val filteredNodes = allNodes.filter { node -> filters.all { filter -> filter.filter(node) } }
        val interpretedItems = filteredNodes.mapNotNull { node -> NodeInterpreter.interpret(node) }
        
        // 【关键更新】使用优化后的 NodeSorter 进行排序和全局去重
        speakableItems = NodeSorter.sort(interpretedItems)
        
        Log.d("OcrA11y_Diag", "=== CONTENT DIAGNOSTICS START ====")
        try {
            printNodeHierarchy(rootNode, 0)
        } catch (e: Exception) {
            Log.e("OcrA11y_Diag", "Error printing node hierarchy: ${e.message}")
        }
        Log.d("OcrA11y_Diag", "=== CONTENT DIAGNOSTICS END ====")
        Log.d("OcrA11y", "Pipeline analysis complete. Found ${speakableItems.size} readable items after deduplication.")

        val usedNodes = speakableItems.map { it.node }.toSet()
        allNodes.forEach { node -> if (!usedNodes.contains(node)) node.recycle() }

        val currentScreenSignature = buildScreenSignature(speakableItems)
        var effectiveNewScreen = isNewScreen

        // 【核心逻辑】根据是否为新页面来决定焦点策略
        if (speakableItems.isNotEmpty()) {
            if (effectiveNewScreen) {
                currentFocusIndex = 0
                Log.d("OcrA11y", "New screen detected, resetting focus to 0.")
            } else {
                // 非新页面，尝试通过文本和位置恢复之前的焦点
                var restoredIndex = -1
                if (lastFocusedItemText != null && lastFocusedItemBounds != null) {
                    // 1. 先尝试完全匹配（文本和位置都相同），但要优先从上次的 index 附近找，防止匹配到页面里同名的其他按钮
                    // 直接找所有完全匹配的
                    val perfectMatches = speakableItems.mapIndexedNotNull { index, item -> 
                        if (item.getSpokenText() == lastFocusedItemText && item.bounds == lastFocusedItemBounds) index else null 
                    }
                    
                    if (perfectMatches.isNotEmpty()) {
                        // 如果有多个（极少见），选离上次 index 最近的；通常只有一个
                        restoredIndex = perfectMatches.minByOrNull { Math.abs(it - currentFocusIndex) } ?: perfectMatches.first()
                    }

                    // 2. 如果没找到，尝试只匹配文本（应对卡片大小微调或输入框光标闪烁导致bounds变化）
                    if (restoredIndex == -1) {
                        val textMatches = speakableItems.mapIndexedNotNull { index, item -> 
                            if (item.getSpokenText() == lastFocusedItemText) index else null 
                        }
                        if (textMatches.isNotEmpty()) {
                             // 关键：当有多个相同文本（比如微信界面里可能有两个空的密码框占位符），
                             // 优先选择 index 和上次 currentFocusIndex 最接近的那个，防止跳回第一个！
                             restoredIndex = textMatches.minByOrNull { Math.abs(it - currentFocusIndex) } ?: textMatches.first()
                        }
                    }
                }

                val contentLooksLikeNewScreen = hasMeaningfulScreenChanged(
                    previousSignature = lastScreenSignature,
                    currentSignature = currentScreenSignature
                )

                if (contentLooksLikeNewScreen) {
                    effectiveNewScreen = true
                    currentFocusIndex = 0
                    Log.d("OcrA11y", "Screen signature changed significantly, treating as a new page and resetting focus.")
                } else if (restoredIndex != -1) {
                    currentFocusIndex = restoredIndex
                    Log.d("OcrA11y", "Focus restored to index $currentFocusIndex (${lastFocusedItemText})")
                } else {
                    // 实在找不到了，保留原 index（防越界处理在下面）而不是粗暴归零
                    // 因为在输入框闪烁时，可能节点短时间抓不到，归零太致命了
                    Log.d("OcrA11y", "Content changed significantly, focus lost, keeping current index if possible.")
                }
            }
            
            // 确保在任何情况下，如果焦点越界，就重置为0
            if (currentFocusIndex >= speakableItems.size) {
                currentFocusIndex = 0
            }
            
            // 记录当前焦点信息，供下次刷新时恢复
            if (currentFocusIndex in speakableItems.indices) {
                lastFocusedItemText = speakableItems[currentFocusIndex].getSpokenText()
                lastFocusedItemBounds = speakableItems[currentFocusIndex].bounds
            }
            
            // 分析完成后，决定是否朗读或仅更新高亮框
            if (effectiveNewScreen) {
                speakCurrentItem()
            } else {
                // 如果是同页面刷新，绝不调用 speak()，让当前的语音(如果有)继续播报
                // 仅更新高亮框的位置，使其紧跟可能已经移动的焦点元素
                if (currentFocusIndex in speakableItems.indices) {
                    updateHighlight(speakableItems[currentFocusIndex].bounds)
                } else {
                    clearHighlight()
                }
            }
        } else {
            currentFocusIndex = -1
            lastFocusedItemText = null
            lastFocusedItemBounds = null
            // 只有在新页面且真的没内容时才提示，避免动态加载过程中的误报
            if (isNewScreen) {
                speak(getString(R.string.no_content_found), interrupt = true)
            }
            clearHighlight()
        }

        // 更新最后分析的包名
        lastPackageName = rootNode?.packageName?.toString()
        lastScreenSignature = currentScreenSignature
        if (rootNode != null) {
            lastWindowId = rootNode.windowId
        }

        isAnalyzing = false
        lastAnalysisTime = System.currentTimeMillis()
    }

    // --- 导航与交互  ---
    private fun speakNext() {
        if (speakableItems.isEmpty()) {
            speak("当前屏幕没有可阅读的内容")
            return
        }
        val nextIndex = currentFocusIndex + 1
        if (nextIndex < speakableItems.size) {
            currentFocusIndex = nextIndex
            speakCurrentItem()
        } else {
            speak(getString(R.string.is_last_item))
        }
    }

    private fun speakPrevious() {
        if (speakableItems.isEmpty()) {
            speak("当前屏幕没有可阅读的内容")
            return
        }
        val prevIndex = currentFocusIndex - 1
        if (prevIndex >= 0) {
            currentFocusIndex = prevIndex
            speakCurrentItem()
        } else {
            speak(getString(R.string.is_first_item))
        }
    }

    private fun speakCurrentItem() {
        if (currentFocusIndex in speakableItems.indices) {
            val item = speakableItems[currentFocusIndex]
            
            // 同步更新保存的焦点信息，确保手动导航后，页面刷新也能回到当前位置
            lastFocusedItemText = item.getSpokenText()
            lastFocusedItemBounds = item.bounds
            
            speak(item.getSpokenText(), interrupt = true)
            updateHighlight(item.bounds)
        } else {
            clearHighlight()
        }
    }

    private fun performClick() {
        if (currentFocusIndex in speakableItems.indices) {
            val currentNode = speakableItems[currentFocusIndex].node
            if (currentNode.isClickable) {
                val success = currentNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                speak(if (success) "已点击" else "点击失败")
            } else {
                var parent = currentNode.parent
                while (parent != null) {
                    if (parent.isClickable) {
                        parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                        speak("已点击父元素")
                        parent.recycle()
                        return
                    }
                    parent = parent.parent
                }
                speak("此项或其父元素均不可点击")
            }
        } else {
            speak("没有可点击的元素")
        }
    }

    private fun speak(text: String, interrupt: Boolean = false) {
        if (!ttsInitialized) return
        if (text.isBlank()) return
        
        // 如果指定了中断，或者当前 TTS 队列中没有内容，则使用 QUEUE_FLUSH 中断之前的播报
        // 否则默认使用 QUEUE_FLUSH 也是合理的，但为了精细控制，我们可以根据参数决定
        val queueMode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_FLUSH
        
        if (interrupt) {
            tts.stop()
        }
        tts.speak(text, queueMode, null, null)
        Log.d("OcrA11y", "Speaking: \"$text\"")
    }

    private fun stopCurrentSpeech() {
        if (!this::tts.isInitialized) {
            return
        }
        tts.stop()
        Log.d("OcrA11yService", "Speech stopped by bottom overlay button.")
    }

    // --- UI 覆盖层管理 ---
    private fun updateHighlight(bounds: Rect) {
        Log.d("Highlight", "Attempting to update highlight to: $bounds")
        if (highlightView?.windowToken == null) {
            Log.w("Highlight", "HighlightView window token is null. Cannot update.")
            return
        }
        highlightLayoutParams.width = bounds.width()
        highlightLayoutParams.height = bounds.height()
        highlightLayoutParams.x = bounds.left
        highlightLayoutParams.y = bounds.top
        windowManager.updateViewLayout(highlightView, highlightLayoutParams)
        Log.d("Highlight", "Highlight view updated successfully.")
    }

    private fun clearHighlight() {
        if (highlightView?.windowToken == null) return
        windowManager.updateViewLayout(highlightView, highlightLayoutParams.apply { width = 0; height = 0 })
        Log.d("Highlight", "Highlight cleared.")
    }

    private fun setupOverlayWindows() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予悬浮窗权限", Toast.LENGTH_LONG).show()
            val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            return
        }

        try {
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            highlightView = HighlightView(this, null)
            windowManager.addView(highlightView, highlightLayoutParams.apply { width = 0; height = 0 })

            overlayView = LayoutInflater.from(this).inflate(R.layout.overlay_controls, null)
            val controlParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                },
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL }

            overlayView?.findViewById<Button>(R.id.btn_previous)?.setOnClickListener { speakPrevious() }
            overlayView?.findViewById<Button>(R.id.btn_next)?.setOnClickListener { speakNext() }
            overlayView?.findViewById<Button>(R.id.btn_stop)?.setOnClickListener {
                stopCurrentSpeech()
            }
            overlayView?.findViewById<Button>(R.id.btn_click)?.apply {
                val longPressHandler = Handler(Looper.getMainLooper())
                var longPressTriggered = false
                val longPressRunnable = Runnable {
                    longPressTriggered = true
                    Log.d("VoiceAssistantUI", "confirm button long press triggered")
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    voiceAssistantManager?.manualWakeUp()
                }

                setOnClickListener {
                    Log.d("VoiceAssistantUI", "confirm button short click")
                    this@OcrA11yService.performClick()
                }

                setOnTouchListener { view, event ->
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            longPressTriggered = false
                            Log.d("VoiceAssistantUI", "confirm button ACTION_DOWN")
                            longPressHandler.postDelayed(
                                longPressRunnable,
                                ViewConfiguration.getLongPressTimeout().toLong()
                            )
                            false
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            longPressHandler.removeCallbacks(longPressRunnable)
                            Log.d("VoiceAssistantUI", "confirm button action=${event.action} longPressTriggered=$longPressTriggered")
                            if (longPressTriggered) {
                                true
                            } else {
                                false
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val isInsideView = event.x in 0f..view.width.toFloat() &&
                                event.y in 0f..view.height.toFloat()
                            if (!isInsideView) {
                                Log.d("VoiceAssistantUI", "confirm button ACTION_MOVE outside view, cancel long press")
                                longPressHandler.removeCallbacks(longPressRunnable)
                            }
                            false
                        }
                        else -> false
                    }
                }
            }

            windowManager.addView(overlayView, controlParams)
            Log.d("OcrA11yService", "Overlay windows added successfully.")
        } catch (e: Exception) {
            Log.e("OcrA11yService", "Failed to create overlay windows", e)
        }
    }

    private fun removeOverlayWindows() {
        highlightView?.let { windowManager.removeView(it); highlightView = null }
        overlayView?.let { windowManager.removeView(it); overlayView = null }
        Log.d("OcrA11yService", "Overlay windows removed.")
    }

    // --- 辅助方法 ---
    private fun releaseItems() {
        if (speakableItems.isNotEmpty()) {
            speakableItems.forEach { it.node.recycle() }
            speakableItems = emptyList()
            Log.d("OcrA11y", "All SpeakableItems released.")
        }
    }

    private fun initializeTts() {
        tts = TextToSpeech(this, this)
    }

    private fun releaseTts() {
        if (this::tts.isInitialized) {
            tts.stop()
            tts.shutdown()
        }
    }

    private fun updateNotification() {
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notification_title_running))
            .setContentText(getString(R.string.notification_text_running))
            .setSmallIcon(R.drawable.ic_notification_icon)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.service_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }
    private fun printNodeHierarchy(node: AccessibilityNodeInfo?, depth: Int) {
        if (node == null) return
        
        // 增加安全检查，防止在节点被回收或状态异常时崩溃
        try {
            val indent = "  ".repeat(depth)
            val text = node.text?.toString() ?: ""
            val desc = node.contentDescription?.toString() ?: ""
            val className = node.className?.toString() ?: "Unknown"

            // 只打印有文本、描述或特定类名的节点，减少噪音
            if (text.isNotBlank() || desc.isNotBlank() || className.contains("WebView") || className.contains("View")) {
                Log.d("OcrA11y_Diag", "${indent}Class: $className, Text: '$text', Desc: '$desc'")
            }

            for (i in 0 until node.childCount) {
                val child = node.getChild(i)
                if (child != null) {
                    printNodeHierarchy(child, depth + 1)
                    // 注意：这里不要 recycle child，因为外部遍历可能还需要它
                }
            }
        } catch (e: Exception) {
            // 捕获 "Cannot perform this action on a not sealed instance" 等异常
            Log.v("OcrA11y_Diag", "Skipped unsealed or recycled node at depth $depth")
        }
    }
    companion object {
        private const val NOTIFICATION_ID = 1
        private const val CHANNEL_ID = "OCR_SERVICE_CHANNEL"
        private const val SCREEN_SIGNATURE_ITEM_COUNT = 6
        private const val SCREEN_SIGNATURE_TEXT_LIMIT = 24
        private const val SCREEN_SIGNATURE_BUCKET_SIZE = 80
        private const val SCREEN_SIGNATURE_OVERLAP_THRESHOLD = 0.4f
    }
    
    // --- 新增的AI功能方法 ---
    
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
                Log.d("OcrA11yService", "Full Screen OCR Result: $text")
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
            val description = zhipuEngine.describeImage(bitmap)
            Log.d("OcrA11yService", "Image Description Result: $description")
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
                val rootNode = rootInActiveWindow
                val pageText = AccessibilityUtils.getAllText(rootNode)
                
                if (pageText.isBlank()) {
                    speak("当前页面无法获取文字内容")
                    floatingBallManager.setLoadingState(false)
                    return@launch
                }
                
                Log.d("OcrA11yService", "Extracted Page Text (length=${pageText.length})")
                
                val summary = zhipuEngine.summarizePageContent(pageText)
                Log.d("OcrA11yService", "Summary Result: $summary")
                
                speak("页面总结：$summary")
                
            } catch (e: Exception) {
                DebugHelper.error("Summary Action Error", e)
                speak("总结失败: ${e.message}")
            } finally {
                floatingBallManager.setLoadingState(false)
            }
        }
    }

    fun performOcrAndSummaryAction() {
        if (!NetworkUtils.isNetworkAvailable(this)) {
            speak("网络不可用，请检查网络设置")
            return
        }

        speak("正在识别文字并总结内容...")
        floatingBallManager.setLoadingState(true)
        performActionWithScreenshot { bitmap ->
            val text = ocrEngine.recognizeText(bitmap)
            if (text.isBlank()) {
                speak("屏幕上未发现可总结的文字")
                return@performActionWithScreenshot
            }

            Log.d("OcrA11yService", "OCR And Summary extracted text length=${text.length}")
            val summary = zhipuEngine.summarizePageContent(text)
            Log.d("OcrA11yService", "OCR And Summary result: $summary")
            speak("总结结果：$summary")
        }
    }

    private fun performActionWithScreenshot(action: suspend (android.graphics.Bitmap) -> Unit) {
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

    private suspend fun takeScreenshotMainDisplay(): android.graphics.Bitmap? = suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                takeScreenshot(
                    android.view.Display.DEFAULT_DISPLAY,
                    java.util.concurrent.Executors.newSingleThreadExecutor(),
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            try {
                                val bitmap = android.graphics.Bitmap.wrapHardwareBuffer(
                                    screenshot.hardwareBuffer,
                                    screenshot.colorSpace
                                )
                                val softwareBitmap = bitmap?.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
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

    private fun buildScreenSignature(items: List<SpeakableItem>): List<String> {
        return items.take(SCREEN_SIGNATURE_ITEM_COUNT).map { item ->
            val text = item.getSpokenText().take(SCREEN_SIGNATURE_TEXT_LIMIT)
            val leftBucket = item.bounds.left / SCREEN_SIGNATURE_BUCKET_SIZE
            val topBucket = item.bounds.top / SCREEN_SIGNATURE_BUCKET_SIZE
            "$text@$leftBucket,$topBucket"
        }
    }

    private fun hasMeaningfulScreenChanged(
        previousSignature: List<String>,
        currentSignature: List<String>
    ): Boolean {
        if (previousSignature.isEmpty() || currentSignature.isEmpty()) {
            return false
        }

        val overlapCount = previousSignature.toSet().intersect(currentSignature.toSet()).size
        val baselineSize = minOf(previousSignature.size, currentSignature.size)
        val overlapRatio = overlapCount.toFloat() / baselineSize.toFloat()
        val firstItemChanged = previousSignature.firstOrNull() != currentSignature.firstOrNull()

        return firstItemChanged && overlapRatio <= SCREEN_SIGNATURE_OVERLAP_THRESHOLD
    }
}
