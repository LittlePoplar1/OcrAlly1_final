// 创建 `traversal` 包
package com.example.ocrally1.traversal
import android.view.accessibility.AccessibilityNodeInfo
/**
 * UI树遍历器
 * 职责：从根节点开始，深度优先遍历所有节点。
 */
object TreeTraverser {
    fun getAllNodes(rootNode: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        rootNode?.let {
            traverse(it, nodes)
            it.recycle() // 根节点由调用者负责，这里我们只用它的子节点
        }
        return nodes
    }
    private fun traverse(node: AccessibilityNodeInfo, list: MutableList<AccessibilityNodeInfo>) {
        // 将当前节点的副本加入列表
        list.add(AccessibilityNodeInfo.obtain(node))
        for (i in 0 until node.childCount) {
            node.getChild(i)?.let { child ->
                traverse(child, list)
                child.recycle()
            }
        }
    }
}