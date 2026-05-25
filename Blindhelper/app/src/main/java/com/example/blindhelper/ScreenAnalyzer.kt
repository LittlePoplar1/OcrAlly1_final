package com.example.blindhelper

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

enum class ContextType {
    SMS,
    WECHAT,
    GENERIC
}

object ScreenAnalyzer {

    fun detectContext(root: AccessibilityNodeInfo?): ContextType {
        if (root == null) return ContextType.GENERIC
        val packageName = root.packageName?.toString() ?: ""
        
        return when {
            packageName.contains("mms") || packageName.contains("messaging") -> ContextType.SMS
            packageName.contains("com.tencent.mm") -> ContextType.WECHAT
            else -> ContextType.GENERIC
        }
    }

    fun findUnlabelledImages(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        if (root == null) return result
        
        // Stack-based traversal to avoid recursion depth issues
        val stack = java.util.Stack<AccessibilityNodeInfo>()
        stack.push(root)
        
        while (stack.isNotEmpty()) {
            val node = stack.pop()
            
            if (isUnlabelledImage(node)) {
                result.add(node)
            }
            
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { stack.push(it) }
            }
        }
        return result
    }

    fun isUnlabelledImage(node: AccessibilityNodeInfo): Boolean {
        val className = node.className?.toString() ?: ""
        val isImage = className == "android.widget.ImageView" || 
                      className == "android.widget.ImageButton"
        val hasNoDescription = node.contentDescription.isNullOrEmpty()
        val isVisible = node.isVisibleToUser
        
        // Relaxed criteria: Don't check isClickable because many images are not clickable but contain text.
        // We rely on focus/click events to filter "interesting" images.
        return isImage && hasNoDescription && isVisible
    }
}
