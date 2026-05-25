package com.example.ocrally1.filter

import android.view.accessibility.AccessibilityNodeInfo

/**
 * 节点过滤器接口
 * 所有过滤器都应实现此接口。
 */
interface NodeFilter {
    /**
     * @param node 待检查的节点
     * @return true 表示节点应该保留，false 表示应该被过滤掉
     */
    fun filter(node: AccessibilityNodeInfo): Boolean
}