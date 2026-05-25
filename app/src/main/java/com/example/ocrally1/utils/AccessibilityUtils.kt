package com.example.ocrally1.utils

import android.view.accessibility.AccessibilityNodeInfo
import android.util.Log

object AccessibilityUtils {
    private const val TAG = "AccessibilityUtils"

    fun getAllText(rootNode: AccessibilityNodeInfo?): String {
        if (rootNode == null) return ""

        val sb = StringBuilder()
        traverseNode(rootNode, sb)
        return sb.toString()
    }

    private fun traverseNode(node: AccessibilityNodeInfo?, sb: StringBuilder) {
        if (node == null) return

        if (node.text != null && node.text.isNotBlank()) {
            sb.append(node.text).append("\n")
        }
        else if (node.contentDescription != null && node.contentDescription.isNotBlank()) {
             sb.append(node.contentDescription).append("\n")
        }

        val childCount = node.childCount
        for (i in 0 until childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNode(child, sb)
            }
        }
    }
}