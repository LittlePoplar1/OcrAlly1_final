package com.example.ocrally1.model

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 可朗读的条目
 * 封装了用于朗读和展示所需的所有语义信息，是新架构的核心数据模型。
 */
data class SpeakableItem(
    // 原始节点引用，注意在使用后要由持有者负责回收
    val node: AccessibilityNodeInfo,
    // 节点的角色，例如“按钮”、“复选框”、“链接”
    val role: String,
    // 节点的状态，例如“已选中”、“已展开”、“未选中”
    val state: String,
    // 节点的主要描述文本，通常来自 text 或 contentDescription
    val description: String,
    // 节点在屏幕上的边界
    val bounds: Rect
) {
    /**
     * 组合角色、状态和描述，生成用于TTS朗读的最终文本。
     */
    fun getSpokenText(): String {
        val parts = mutableListOf<String>()
        if (state.isNotBlank()) {
            parts.add(state)
        }
        if (role.isNotBlank() && description.isNotBlank()) {
            parts.add("$role, $description")
        } else if (role.isNotBlank()) {
            parts.add(role)
        } else if (description.isNotBlank()) {
            parts.add(description)
        }
        return parts.joinToString(", ")
    }
}