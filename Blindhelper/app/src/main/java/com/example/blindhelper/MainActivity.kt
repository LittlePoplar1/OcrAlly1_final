package com.example.blindhelper

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : AppCompatActivity() {

    private lateinit var statusTextView: TextView
    private lateinit var enableButton: Button
    private lateinit var testOcrButton: Button
    private lateinit var ocrResultTextView: TextView
    private lateinit var ocrEngine: OcrEngine
    private lateinit var overlayPermissionButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusTextView = findViewById(R.id.tv_service_status)
        enableButton = findViewById(R.id.btn_enable_service)
        testOcrButton = findViewById(R.id.btn_test_ocr)
        ocrResultTextView = findViewById(R.id.tv_ocr_result)
        overlayPermissionButton = findViewById(R.id.btn_overlay_permission)
        
        ocrEngine = OcrEngine(this)

        enableButton.setOnClickListener {
            openAccessibilitySettings()
        }
        
        testOcrButton.setOnClickListener {
            runOcrTest()
        }

        overlayPermissionButton.setOnClickListener {
            requestOverlayPermission()
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } else {
            Toast.makeText(this, "悬浮窗权限已获取", Toast.LENGTH_SHORT).show()
        }
    }

    private fun runOcrTest() {
        ocrResultTextView.text = "正在测试 OCR..."
        testOcrButton.isEnabled = false
        
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Create a bitmap with text "Hello World"
                val bitmap = createTestBitmap("测试成功 Hello World")
                val result = ocrEngine.recognizeText(bitmap)
                
                withContext(Dispatchers.Main) {
                    if (result.contains("Hello") || result.contains("测试")) {
                        ocrResultTextView.text = "OCR 测试通过！\n识别结果: $result"
                        ocrResultTextView.setTextColor(Color.GREEN)
                    } else {
                        ocrResultTextView.text = "OCR 测试完成但结果不符。\n识别结果: $result"
                        ocrResultTextView.setTextColor(Color.RED)
                    }
                    testOcrButton.isEnabled = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    ocrResultTextView.text = "OCR 测试失败: ${e.message}"
                    ocrResultTextView.setTextColor(Color.RED)
                    testOcrButton.isEnabled = true
                }
            }
        }
    }

    private fun createTestBitmap(text: String): Bitmap {
        val width = 400
        val height = 100
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        
        val paint = Paint().apply {
            color = Color.BLACK
            textSize = 40f
            isAntiAlias = true
        }
        canvas.drawText(text, 20f, 60f, paint)
        return bitmap
    }

    override fun onResume() {
        super.onResume()
        checkServiceStatus()
        checkOverlayPermission()
    }

    private fun checkOverlayPermission() {
        if (Settings.canDrawOverlays(this)) {
            overlayPermissionButton.isEnabled = false
            overlayPermissionButton.text = "悬浮窗权限已开启"
        } else {
            overlayPermissionButton.isEnabled = true
            overlayPermissionButton.text = "开启悬浮窗权限"
        }
    }

    private fun checkServiceStatus() {
        if (isAccessibilityServiceEnabled()) {
            statusTextView.text = getString(R.string.service_enabled)
            statusTextView.setTextColor(getColor(android.R.color.holo_green_dark))
            enableButton.isEnabled = false
            enableButton.text = getString(R.string.service_enabled)
        } else {
            statusTextView.text = getString(R.string.service_disabled)
            statusTextView.setTextColor(getColor(android.R.color.holo_red_dark))
            enableButton.isEnabled = true
            enableButton.text = getString(R.string.enable_service)
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabledServices = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
        for (service in enabledServices) {
            if (service.resolveInfo.serviceInfo.packageName == packageName &&
                service.resolveInfo.serviceInfo.name == InsightAccessibilityService::class.java.name
            ) {
                return true
            }
        }
        return false
    }

    private fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        startActivity(intent)
    }
}
