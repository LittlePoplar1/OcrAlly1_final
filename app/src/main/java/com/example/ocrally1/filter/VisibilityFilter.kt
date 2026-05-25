
package com.example.ocrally1.filter

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 可见性过滤器
 * 职责：过滤掉在屏幕上不可见、尺寸过小或超出屏幕范围的节点。
 */
object VisibilityFilter : NodeFilter {
    override fun filter(node: AccessibilityNodeInfo): Boolean {
        if (!node.isVisibleToUser) return false

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        // 过滤掉尺寸过小的节点 (可能是不可见的锚点)
        if (bounds.width() < 5 || bounds.height() < 5) return false

        // 获取屏幕的宽高，放宽一点下边界，有些桌面组件可能会延伸到屏幕下方一点点
        val screenWidth = android.content.res.Resources.getSystem().displayMetrics.widthPixels
        val screenHeight = android.content.res.Resources.getSystem().displayMetrics.heightPixels + 200

        // 过滤掉完全超出屏幕范围的节点
        if (bounds.right <= 0 || bounds.bottom <= 0 || 
            bounds.left >= screenWidth || bounds.top >= screenHeight) {
            return false
        }

        return true
    }
}