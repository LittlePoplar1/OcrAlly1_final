package com.example.ocrally1.filter

import android.view.accessibility.AccessibilityNodeInfo

/**
 * 重要性过滤器 - 稳定通用版
 * 职责：过滤掉不重要的节点，优先保证主流应用（如QQ）的兼容性。
 */
object ImportanceFilter : NodeFilter {
    override fun filter(node: AccessibilityNodeInfo): Boolean {
        // 1. 优先保留可点击的或可聚焦的，这通常是交互核心
        if (node.isClickable || node.isFocusable || node.isAccessibilityFocused) {
            // 但要进行二次检查，如果它是一个空的布局，且没有子节点，则过滤掉
            if (node.isClickable && node.className?.toString()?.contains("Layout", ignoreCase = true) == true) {
                val text = node.text?.toString()
                val contentDesc = node.contentDescription?.toString()
                if (text.isNullOrBlank() && contentDesc.isNullOrBlank()) {
                    // 如果这个空的布局连子节点都没有，那肯定是纯纯的噪音
                    if (node.childCount == 0) {
                        return false
                    }
                    // 如果它有子节点，我们先保留它，交给 Interpreter 去判断是否要忽略外壳
                }
            }
            return true
        }

        // 2. 如果节点不可交互，则检查其内容
        val text = node.text?.toString()
        val contentDesc = node.contentDescription?.toString()

        // 3. 保留有文本内容的视图
        if (!text.isNullOrBlank()) {
            if (text.trim().any { it.isLetterOrDigit() }) {
                return true
            }
        }

        // 4. 保留有内容描述的视图
        if (!contentDesc.isNullOrBlank()) {
            if (contentDesc.trim().any { it.isLetterOrDigit() }) {
                return true
            }
        }

        // 5. 默认过滤掉既不可交互又无内容的节点
        return false
    }
}