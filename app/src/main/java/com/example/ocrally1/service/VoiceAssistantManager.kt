package com.example.ocrally1.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Base64
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.example.ocrally1.BuildConfig
import com.example.ocrally1.llm.ZhipuEngine
import com.example.ocrally1.network.BaiduSpeechRequest
import com.example.ocrally1.network.RetrofitClient
import com.example.ocrally1.utils.NetworkUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import kotlin.math.max

enum class VoiceActionType {
    VOLUME_UP,
    VOLUME_DOWN,
    OCR,
    OCR_AND_SUMMARY,
    DESCRIPTION,
    SUMMARY,
    CLOSE,
    HELP,
    INTRO,
    UNKNOWN
}

class VoiceAssistantManager(
    private val context: Context,
    private val actionCallback: VoiceActionCallback
) {

    interface VoiceActionCallback {
        fun onPerformOcr()
        fun onPerformDescription()
        fun onPerformSummary()
        fun onPerformOcrAndSummary()
        fun onCloseAssistant()
        fun onSpeak(text: String)
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val bufferLock = Any()
    private val zhipuEngine = ZhipuEngine(context)

    private var audioRecord: AudioRecord? = null
    private var recordingJob: Job? = null
    private var autoStopRunnable: Runnable? = null
    private var accessToken: String? = null
    private var tokenExpireTime = 0L
    private var currentSessionId = 0L
    private var listeningStartedAt = 0L
    private var isListening = false
    private var isWaitingForCommand = false
    private var recordedAudio = ByteArrayOutputStream()

    fun startListening() {
        if (isListening) {
            return
        }

        if (!NetworkUtils.isNetworkAvailable(context)) {
            val message = "网络不可用，无法使用语音识别"
            Log.e("VoiceAssistant", message)
            actionCallback.onSpeak(message)
            return
        }

        if (speechApiKey().isBlank() || speechSecretKey().isBlank()) {
            val message = "请先配置百度语音识别密钥"
            Log.e("VoiceAssistant", message)
            actionCallback.onSpeak(message)
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.e("VoiceAssistant", "Record audio permission not granted")
            actionCallback.onSpeak("请先打开应用授予录音权限")
            return
        }

        mainHandler.post {
            try {
                currentSessionId = System.currentTimeMillis()
                listeningStartedAt = System.currentTimeMillis()
                isListening = true
                isWaitingForCommand = true
                synchronized(bufferLock) {
                    recordedAudio = ByteArrayOutputStream()
                }

                val recorder = createAudioRecord()
                if (recorder == null) {
                    isListening = false
                    isWaitingForCommand = false
                    actionCallback.onSpeak("无法启动麦克风，请稍后重试")
                    return@post
                }

                audioRecord = recorder
                recorder.startRecording()
                logState("audio recording started")
                startRecordingLoop(recorder)
                scheduleAutoStop()
            } catch (e: Exception) {
                Log.e("VoiceAssistant", "[$currentSessionId] Error starting Baidu ASR recording", e)
                isListening = false
                isWaitingForCommand = false
                safeReleaseAudioRecord()
                actionCallback.onSpeak("语音识别启动失败，请重试")
            }
        }
    }

    fun stopListeningAndProcess() {
        mainHandler.post {
            stopRecording(processResult = true)
        }
    }

    fun manualWakeUp() {
        mainHandler.post {
            if (isListening) {
                return@post
            }
            logState("manualWakeUp invoked")
            startListening()
        }
    }

    fun release() {
        mainHandler.post {
            logState("release invoked")
            stopRecording(processResult = false)
            scope.cancel()
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecord(): AudioRecord? {
        val minBufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufferSize <= 0) {
            Log.e("VoiceAssistant", "[$currentSessionId] Invalid minBufferSize=$minBufferSize")
            return null
        }

        val bufferSize = max(minBufferSize, SAMPLE_RATE * 2)
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            bufferSize
        )
        return recorder.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
    }

    private fun startRecordingLoop(recorder: AudioRecord) {
        val bufferSize = max(
            AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ),
            SAMPLE_RATE
        )
        val buffer = ByteArray(bufferSize)
        recordingJob = scope.launch(Dispatchers.IO) {
            while (isActive && isListening) {
                val readCount = recorder.read(buffer, 0, buffer.size)
                if (readCount > 0) {
                    synchronized(bufferLock) {
                        recordedAudio.write(buffer, 0, readCount)
                    }
                } else if (readCount < 0) {
                    Log.e("VoiceAssistant", "[$currentSessionId] AudioRecord read failed: $readCount")
                    break
                }
            }
            logState("recording loop ended")
        }
    }

    private fun stopRecording(processResult: Boolean) {
        if (!isListening && !isWaitingForCommand) {
            return
        }

        clearAutoStop()
        val shouldProcess = processResult && isWaitingForCommand
        isListening = false
        isWaitingForCommand = shouldProcess
        safeReleaseAudioRecord()
        val job = recordingJob
        recordingJob = null

        scope.launch {
            job?.join()
            val audioBytes = synchronized(bufferLock) {
                recordedAudio.toByteArray()
            }
            if (shouldProcess) {
                recognizeCommand(audioBytes)
            } else {
                logState("recording discarded")
            }
        }
    }

    private fun safeReleaseAudioRecord() {
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
    }

    private suspend fun recognizeCommand(audioBytes: ByteArray) {
        if (audioBytes.size < MIN_AUDIO_BYTES) {
            mainHandler.post {
                isWaitingForCommand = false
                actionCallback.onSpeak("没听清指令")
            }
            return
        }

        scope.launch(Dispatchers.IO) {
            try {
                val token = getValidToken()
                if (token.isBlank()) {
                    mainHandler.post {
                        isWaitingForCommand = false
                        actionCallback.onSpeak("获取百度语音识别授权失败")
                    }
                    return@launch
                }

                val request = BaiduSpeechRequest(
                    format = "pcm",
                    rate = SAMPLE_RATE,
                    channel = 1,
                    cuid = getCuid(),
                    token = token,
                    speech = Base64.encodeToString(audioBytes, Base64.NO_WRAP),
                    len = audioBytes.size,
                    devPid = BAIDU_DEV_PID
                )

                val response = RetrofitClient.instance.recognizeSpeech(request)
                Log.d(
                    "VoiceAssistant",
                    "[$currentSessionId] Baidu ASR response errorNo=${response.errorNo} errorMsg=${response.errorMsg} result=${response.result}"
                )

                val text = response.result?.firstOrNull().orEmpty()
                if (response.errorNo == 0 && text.isNotBlank()) {
                    mainHandler.post {
                        deliverResult(text)
                    }
                } else {
                    mainHandler.post {
                        isWaitingForCommand = false
                        actionCallback.onSpeak(mapAsrError(response.errorNo, response.errorMsg))
                    }
                }
            } catch (e: Exception) {
                Log.e("VoiceAssistant", "[$currentSessionId] Baidu ASR request failed", e)
                mainHandler.post {
                    isWaitingForCommand = false
                    actionCallback.onSpeak("语音识别失败，请检查网络后重试")
                }
            }
        }
    }

    private suspend fun getValidToken(): String {
        if (!accessToken.isNullOrBlank() && System.currentTimeMillis() < tokenExpireTime) {
            return accessToken.orEmpty()
        }

        return try {
            val response = RetrofitClient.instance.getAccessToken(
                clientId = speechApiKey(),
                clientSecret = speechSecretKey()
            )
            accessToken = response.accessToken
            tokenExpireTime = System.currentTimeMillis() + (response.expiresIn * 1000L) - 86400000L
            response.accessToken
        } catch (e: Exception) {
            Log.e("VoiceAssistant", "[$currentSessionId] Failed to get Baidu token", e)
            ""
        }
    }

    private fun getCuid(): String {
        return Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ANDROID_ID
        ) ?: context.packageName
    }

    private fun mapAsrError(errorNo: Int?, errorMsg: String?): String {
        return when (errorNo) {
            3300 -> "语音数据异常，请重试"
            3301 -> "没有听清指令，请重试"
            3302, 3304, 3305 -> "请在百度智能云开通语音识别服务"
            3307, 3310 -> "网络异常，请稍后重试"
            3312 -> "录音格式不受支持"
            else -> errorMsg?.takeIf { it.isNotBlank() } ?: "语音识别失败，请重试"
        }
    }

    private fun processCommand(text: String): Boolean {
        val command = text
        val normalizedCommand = normalizeForIntent(command)
        Log.d("VoiceAssistant", "Processing command: raw=$command normalized=$normalizedCommand")

        scope.launch {
            val aiIntentResult = zhipuEngine.understandVoiceCommand(command)
            val fallbackAction = resolveIntent(normalizedCommand)
            val resolvedAction = if (aiIntentResult.action != VoiceActionType.UNKNOWN) {
                aiIntentResult.action
            } else {
                fallbackAction ?: VoiceActionType.UNKNOWN
            }

            Log.d(
                "VoiceAssistant",
                "AI intent result action=${aiIntentResult.action} reply=${aiIntentResult.reply} fallback=$fallbackAction resolved=$resolvedAction"
            )

            mainHandler.post {
                executeResolvedAction(
                    action = resolvedAction,
                    reply = aiIntentResult.reply
                )
            }
        }
        return true
    }

    private fun executeResolvedAction(action: VoiceActionType, reply: String?): Boolean {
        return when (action) {
            VoiceActionType.VOLUME_UP -> {
                actionCallback.onSpeak(reply ?: "音量已调大")
                adjustVolume(AudioManager.ADJUST_RAISE)
                true
            }
            VoiceActionType.VOLUME_DOWN -> {
                actionCallback.onSpeak(reply ?: "音量已调小")
                adjustVolume(AudioManager.ADJUST_LOWER)
                true
            }
            VoiceActionType.OCR_AND_SUMMARY -> {
                actionCallback.onSpeak(reply ?: "收到，正在识别文字并总结内容")
                actionCallback.onPerformOcrAndSummary()
                true
            }
            VoiceActionType.OCR -> {
                actionCallback.onSpeak(reply ?: "收到，正在进行文字识别")
                actionCallback.onPerformOcr()
                true
            }
            VoiceActionType.DESCRIPTION -> {
                actionCallback.onSpeak(reply ?: "收到，正在进行图片识别")
                actionCallback.onPerformDescription()
                true
            }
            VoiceActionType.SUMMARY -> {
                actionCallback.onSpeak(reply ?: "收到，正在总结页面")
                actionCallback.onPerformSummary()
                true
            }
            VoiceActionType.CLOSE -> {
                actionCallback.onSpeak(reply ?: "好的，小光已关闭服务")
                actionCallback.onCloseAssistant()
                true
            }
            VoiceActionType.HELP -> {
                actionCallback.onSpeak(reply ?: "你可以让我调大音量、调小音量、朗读当前页面、描述画面、总结页面，或者识别并总结")
                true
            }
            VoiceActionType.INTRO -> {
                actionCallback.onSpeak(reply ?: "我是视障助手，可以帮你识别文字、识别图片、总结页面和调节音量")
                true
            }
            VoiceActionType.UNKNOWN -> {
                actionCallback.onSpeak(reply ?: "小光听不懂这个指令哦")
                false
            }
        }
    }

    private fun resolveIntent(command: String): VoiceActionType? {
        if (command.isBlank()) {
            return null
        }

        val scores = mutableMapOf<VoiceActionType, Int>()

        addKeywordScores(scores, command, VoiceActionType.VOLUME_UP, VOLUME_UP_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.VOLUME_DOWN, VOLUME_DOWN_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.OCR, OCR_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.OCR_AND_SUMMARY, OCR_AND_SUMMARY_KEYWORDS, 12)
        addKeywordScores(scores, command, VoiceActionType.DESCRIPTION, DESCRIPTION_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.SUMMARY, SUMMARY_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.CLOSE, CLOSE_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.HELP, HELP_KEYWORDS, 10)
        addKeywordScores(scores, command, VoiceActionType.INTRO, INTRO_KEYWORDS, 10)

        addKeywordScores(scores, command, VoiceActionType.SUMMARY, SUMMARY_VERBS, 5)
        addKeywordScores(scores, command, VoiceActionType.SUMMARY, CURIOSITY_CUES, 3)
        addKeywordScores(scores, command, VoiceActionType.SUMMARY, CONTENT_CUES, 2)
        addKeywordScores(scores, command, VoiceActionType.OCR, READ_VERBS, 6)
        addKeywordScores(scores, command, VoiceActionType.OCR, PAGE_TEXT_CUES, 3)
        addKeywordScores(scores, command, VoiceActionType.DESCRIPTION, VISION_CUES, 6)
        addKeywordScores(scores, command, VoiceActionType.HELP, HELP_CUES, 4)

        if (matchesAny(command, PAGE_OBJECT_CUES) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.SUMMARY, 6)
        }
        if (matchesAny(command, PAGE_OBJECT_CUES) && matchesAny(command, READ_VERBS)) {
            increaseScore(scores, VoiceActionType.OCR, 7)
        }
        if (matchesAny(command, PAGE_OBJECT_CUES) && matchesAny(command, VISION_CUES)) {
            increaseScore(scores, VoiceActionType.DESCRIPTION, 6)
        }
        if (matchesAny(command, CONTENT_CUES) && matchesAny(command, READ_VERBS)) {
            increaseScore(scores, VoiceActionType.OCR, 5)
        }
        if (matchesAny(command, CONTENT_CUES) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.SUMMARY, 5)
        }
        if (matchesAny(command, CURIOSITY_CUES) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.SUMMARY, 4)
        }
        if (matchesAny(command, READ_VERBS) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.OCR_AND_SUMMARY, 7)
        }
        if (matchesAny(command, ORDER_CUES) && matchesAny(command, READ_VERBS) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.OCR_AND_SUMMARY, 8)
        }
        if (matchesAny(command, UNKNOWN_CONTENT_CUES) && matchesAny(command, READ_VERBS)) {
            increaseScore(scores, VoiceActionType.OCR, 6)
        }
        if (matchesAny(command, UNKNOWN_CONTENT_CUES) && matchesAny(command, SUMMARY_VERBS)) {
            increaseScore(scores, VoiceActionType.SUMMARY, 4)
        }

        val bestMatch = scores.maxWithOrNull(
            compareBy<Map.Entry<VoiceActionType, Int>> { it.value }
                .thenBy { intentPriority(it.key) }
        ) ?: return null

        return if (bestMatch.value >= INTENT_SCORE_THRESHOLD) {
            bestMatch.key
        } else {
            null
        }
    }

    private fun addKeywordScores(
        scores: MutableMap<VoiceActionType, Int>,
        command: String,
        intent: VoiceActionType,
        keywords: List<String>,
        weight: Int
    ) {
        keywords.forEach { keyword ->
            if (command.contains(keyword)) {
                increaseScore(scores, intent, weight)
            }
        }
    }

    private fun increaseScore(
        scores: MutableMap<VoiceActionType, Int>,
        intent: VoiceActionType,
        amount: Int
    ) {
        scores[intent] = (scores[intent] ?: 0) + amount
    }

    private fun intentPriority(intent: VoiceActionType): Int {
        return when (intent) {
            VoiceActionType.OCR_AND_SUMMARY -> 9
            VoiceActionType.OCR -> 8
            VoiceActionType.SUMMARY -> 7
            VoiceActionType.DESCRIPTION -> 6
            VoiceActionType.VOLUME_UP, VoiceActionType.VOLUME_DOWN -> 5
            VoiceActionType.CLOSE -> 4
            VoiceActionType.HELP -> 3
            VoiceActionType.INTRO -> 2
            VoiceActionType.UNKNOWN -> 1
        }
    }

    private fun adjustVolume(direction: Int) {
        audioManager.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            direction,
            AudioManager.FLAG_SHOW_UI
        )
    }

    private fun normalizeText(text: String): String {
        return text.replace(" ", "")
            .replace("，", "")
            .replace("。", "")
            .replace("？", "")
            .replace("；", "")
            .replace("：", "")
            .replace("！", "")
            .trim()
    }

    private fun normalizeForIntent(text: String): String {
        var normalized = normalizeText(text)
        FILLER_PHRASES.forEach { phrase ->
            normalized = normalized.replace(phrase, "")
        }
        return normalized
    }

    private fun matchesAny(command: String, keywords: List<String>): Boolean {
        return keywords.any(command::contains)
    }

    private fun deliverResult(rawText: String?) {
        clearAutoStop()
        val text = normalizeText(rawText ?: "")
        logState("deliverResult raw=$rawText normalized=$text elapsedMs=${System.currentTimeMillis() - listeningStartedAt}")
        isListening = false
        isWaitingForCommand = false
        processCommand(text)
    }

    private fun scheduleAutoStop() {
        clearAutoStop()
        val runnable = Runnable {
            if (!isListening || !isWaitingForCommand) {
                return@Runnable
            }
            logState("autoStop fired after timeout")
            stopRecording(processResult = true)
        }
        autoStopRunnable = runnable
        logState("scheduleAutoStop delayMs=$MAX_LISTEN_DURATION_MS")
        mainHandler.postDelayed(runnable, MAX_LISTEN_DURATION_MS)
    }

    private fun clearAutoStop() {
        autoStopRunnable?.let(mainHandler::removeCallbacks)
        autoStopRunnable = null
    }

    private fun speechApiKey(): String {
        return BuildConfig.BAIDU_SPEECH_API_KEY.ifBlank { BuildConfig.BAIDU_API_KEY }
    }

    private fun speechSecretKey(): String {
        return BuildConfig.BAIDU_SPEECH_SECRET_KEY.ifBlank { BuildConfig.BAIDU_SECRET_KEY }
    }

    private fun logState(message: String) {
        Log.d(
            "VoiceAssistant",
            "[$currentSessionId] $message | isListening=$isListening isWaitingForCommand=$isWaitingForCommand"
        )
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val BAIDU_DEV_PID = 1537
        private const val MAX_LISTEN_DURATION_MS = 4000L
        private const val MIN_AUDIO_BYTES = 3200
        private const val INTENT_SCORE_THRESHOLD = 6
        private val FILLER_PHRASES = listOf(
            "请帮我",
            "请你帮我",
            "请你",
            "帮我",
            "麻烦你",
            "麻烦",
            "可以帮我",
            "可以",
            "一下",
            "一下子",
            "当前",
            "现在",
            "这个",
            "这页",
            "一下吧",
            "好吗",
            "谢谢",
            "小光小光",
            "小光",
            "助手",
            "我想",
            "我想要",
            "我希望",
            "能不能",
            "可不可以",
            "请问",
            "麻烦帮我",
            "帮忙",
            "拜托",
            "对于",
            "关于"
        )
        private val VOLUME_UP_KEYWORDS = listOf(
            "调大音量",
            "把音量调大",
            "音量调大",
            "声音调大",
            "把声音调大",
            "大点声",
            "声音大一点",
            "音量大一点",
            "提高音量",
            "增大音量"
        )
        private val VOLUME_DOWN_KEYWORDS = listOf(
            "调小音量",
            "把音量调小",
            "音量调小",
            "声音调小",
            "把声音调小",
            "小点声",
            "声音小一点",
            "音量小一点",
            "降低音量",
            "减小音量"
        )
        private val OCR_KEYWORDS = listOf(
            "文字识别",
            "识别文字",
            "读一下",
            "读取文字",
            "朗读文字",
            "识别这段文字",
            "识别当前文字",
            "帮我读",
            "读出文字",
            "朗读一下",
            "朗读当前页面",
            "朗读页面内容",
            "读一下当前页面",
            "读一下这个页面",
            "把页面读出来",
            "把当前页面读出来",
            "念一下",
            "念给我听"
        )
        private val OCR_AND_SUMMARY_KEYWORDS = listOf(
            "识别并总结",
            "先识别再总结",
            "文字识别并总结",
            "帮我识别并总结",
            "一键识别总结",
            "识别文字并总结",
            "读取并总结",
            "提取文字并总结"
        )
        private val DESCRIPTION_KEYWORDS = listOf(
            "图片识别",
            "识别图片",
            "页面描述",
            "描述画面",
            "这是什么",
            "帮我看看",
            "看看图片",
            "看看画面",
            "描述当前页面",
            "描述这个页面"
        )
        private val SUMMARY_KEYWORDS = listOf(
            "页面总结",
            "总结页面",
            "总结一下",
            "帮我总结",
            "总结当前页面",
            "请帮我总结页面",
            "总结这个页面",
            "概括页面",
            "概括一下页面",
            "总结内容",
            "总结当前内容",
            "总结一下当前页面",
            "当前页面讲了什么",
            "页面讲了什么",
            "页面内容是什么",
            "告诉我页面内容",
            "当前页面在讲什么"
        )
        private val CLOSE_KEYWORDS = listOf(
            "关闭助手",
            "退出助手",
            "停止助手",
            "关闭语音助手",
            "退出语音助手"
        )
        private val HELP_KEYWORDS = listOf(
            "你能做什么",
            "你可以做什么",
            "怎么用",
            "如何使用",
            "帮助我",
            "帮助",
            "有哪些功能"
        )
        private val INTRO_KEYWORDS = listOf(
            "你是谁",
            "你叫什么",
            "介绍一下你自己"
        )
        private val READ_VERBS = listOf(
            "朗读",
            "读一下",
            "读",
            "读给我听",
            "念一下",
            "念",
            "念给我听",
            "读出来",
            "读取",
            "播报",
            "说给我听"
        )
        private val SUMMARY_VERBS = listOf(
            "总结",
            "概括",
            "归纳",
            "提炼",
            "梳理",
            "讲了什么",
            "说了什么",
            "内容是什么",
            "主要内容",
            "重点是什么"
        )
        private val PAGE_OBJECT_CUES = listOf(
            "页面",
            "当前页面",
            "屏幕",
            "这里",
            "这页",
            "这个页面"
        )
        private val PAGE_TEXT_CUES = listOf(
            "页面内容",
            "当前页面内容",
            "页面文字",
            "文字内容",
            "这段内容",
            "这些文字"
        )
        private val CONTENT_CUES = listOf(
            "内容",
            "文字",
            "信息",
            "这段",
            "写了什么",
            "讲什么"
        )
        private val CURIOSITY_CUES = listOf(
            "很好奇",
            "想知道",
            "不知道",
            "不清楚",
            "看不懂",
            "不明白",
            "搞不懂"
        )
        private val UNKNOWN_CONTENT_CUES = listOf(
            "不知道当前页面讲了什么",
            "不知道页面讲了什么",
            "看不懂当前页面",
            "不清楚页面内容",
            "不知道写了什么"
        )
        private val VISION_CUES = listOf(
            "画面",
            "图片",
            "图里",
            "屏幕上有什么",
            "是什么",
            "看到了什么",
            "帮我看看"
        )
        private val ORDER_CUES = listOf(
            "并",
            "然后",
            "再",
            "顺便",
            "之后",
            "同时"
        )
        private val HELP_CUES = listOf(
            "怎么操作",
            "怎么使用",
            "怎么控制",
            "有哪些指令"
        )
    }
}
