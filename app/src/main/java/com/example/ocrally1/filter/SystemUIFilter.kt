package com.example.ocrally1.filter

import android.view.accessibility.AccessibilityNodeInfo

/**
 * 系统UI过滤器
 * 职责：过滤掉系统UI元素，如状态栏、导航栏等。
 */
object SystemUIFilter : NodeFilter {
    override fun filter(node: AccessibilityNodeInfo): Boolean {
        val packageName = node.packageName?.toString() ?: ""
        // 过滤掉系统UI的包名 (注意：不要把桌面启动器 launcher 给过滤了，否则无法读取桌面图标)
        // com.huawei.android.launcher 是华为的桌面，不应该被当做纯系统UI过滤掉。
        return packageName != "com.android.systemui"
    }
}
