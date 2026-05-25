
package com.example.ocrally1.permission

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity

class MediaProjectionPermissionActivity : AppCompatActivity() {

    // 使用现代的 Activity Result API
    private val requestMediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            // 将 resultCode 和 data 直接传递给发送函数
            sendResultToService(result.resultCode, result.data)
            // 处理完毕后立即关闭 Activity
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Activity 透明，无需设置布局
        requestMediaProjectionPermission()
    }

    private fun requestMediaProjectionPermission() {
        val mediaProjectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val intent = mediaProjectionManager.createScreenCaptureIntent()
        requestMediaProjectionLauncher.launch(intent)
    }

    /**
     * 将权限请求结果通过广播发送给 OcrA11yService
     * @param resultCode 结果码 (Activity.RESULT_OK 或 RESULT_CANCELED)
     * @param data 授权成功后返回的 Intent
     */
    private fun sendResultToService(resultCode: Int, data: Intent?) {
        val intent = Intent(ACTION_MEDIA_PROJECTION_RESULT).apply {
            // 修改1: 发送 resultCode，这是最关键的信息
            putExtra(EXTRA_RESULT_CODE, resultCode)
            // 修改2: 只有当授权成功时，才发送 data
            if (resultCode == Activity.RESULT_OK && data != null) {
                putExtra(EXTRA_DATA, data)
            }
            // 修改3: 移除了 `package` 和 `setClassName`，使用更安全的隐式广播
            // 因为 OcrA11yService 已经动态注册了匹配此 action 的接收器
        }
        sendBroadcast(intent)
    }

    companion object {
        const val ACTION_MEDIA_PROJECTION_RESULT = "com.example.ocrally1.ACTION_MEDIA_PROJECTION_RESULT"
        // 修改4: 移除了不再使用的 EXTRA_RESULT (布尔值)
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_DATA = "extra_data"
    }
}