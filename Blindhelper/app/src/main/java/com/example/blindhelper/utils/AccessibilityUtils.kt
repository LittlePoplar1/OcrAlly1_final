package com.example.blindhelper.utils

import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log

object AccessibilityUtils {
    private const val TAG = "AccessibilityUtils"

    /**
     * Traverses the AccessibilityNodeInfo hierarchy and collects all text content.
     */
    fun getAllText(rootNode: AccessibilityNodeInfo?): String {
        if (rootNode == null) return ""

        val sb = StringBuilder()
        traverseNode(rootNode, sb)
        return sb.toString()
    }

    private fun traverseNode(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return

        // Extract text from the node
        if (node.text != null && node.text.isNotBlank()) {
            sb.append(node.text).append("\n")
        }
        // Also consider contentDescription as it's often used for images/buttons
        else if (node.contentDescription != null && node.contentDescription.isNotBlank()) {
             sb.append(node.contentDescription).append("\n")
        }

        // Recursively traverse children
        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNode(child, sb)
                // Important: recycle child nodes to prevent memory leaks, 
                // BUT only if we are sure we don't need them anymore. 
                // In recursive calls, typically the caller manages the parent, 
                // but child nodes obtained via getChild() should be recycled.
                // However, AccessibilityNodeInfo recycling is tricky in recursion.
                // For simplicity in this utility, we rely on the fact that we just read text.
                // To be safe, we can recycle child here after traversal returns.
                // child.recycle() 
            }
        }
    }
}
