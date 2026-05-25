// 文件路径: app/src/main/java/com/example.ocrally1/interpretation/NodeInterpreter.kt
package com.example.ocrally1.interpretation
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import com.example.ocrally1.model.SpeakableItem
import android.graphics.Rect
import android.util.Log
/**
 * 节点解读器 - 智能兼容版
 * 职责：使用更智能的冗余检测，兼容不同App（如B站、QQ）的UI结构。
 */
object NodeInterpreter {
    fun interpret(node: AccessibilityNodeInfo): SpeakableItem? {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        if (bounds.width() < 10 || bounds.height() < 10) return null
        val description = getDescription(node).clean()
        if (description.isNotBlank()) {
            // 调用新的、更智能的冗余检查函数
            if (isRedundant(node, description)) {
                Log.d("NodeInterpreter_Smart", "Redundant child (\"$description\") ignored.")
                return null
            }
        }
        val role = getRole(node)
        val state = getState(node)
        
        // 如果节点没有描述，但有点击事件且是一个容器（如FrameLayout），尽量不作为独立阅读单元抛出（避免读出空白框）
        // 除非它是图片等特殊组件
        if (description.isBlank() && role.isBlank()) {
            if (node.isClickable && !node.className.toString().contains("Image", ignoreCase = true)) {
                // 如果它是个可点击的空壳，而且它没有子节点，那它就是个没用的点击区域
                if (node.childCount == 0) {
                    return null
                }
                // 如果它有子节点，说明它的文本可能在子节点里，外层这个壳子我们不发声，让子节点发声
                return null
            }
            
            // 既没有描述也没有role，也不是可点击的图片，那大概率是没用的节点
            return null
        }
        
        // 【关键修复】如果读出的是自己应用的包名或者服务名，过滤掉，避免总是读“ocr服务”
        if (description.contains("视障助手服务已开启", ignoreCase = true) || description.contains("OcrA11y1", ignoreCase = true)) {
            // 如果是在桌面上读到了这个，很可能是把悬浮球本身或者后台通知给抓进去了
            if (node.packageName?.toString() != "com.example.ocrally1") {
                 return null
            }
        }

        return SpeakableItem(node, role, state, description, bounds)
    }
    /**
     * 智能冗余检查
     * @param childNode 当前正在检查的子节点
     * @param childText 子节点清理后的文本
     * @return true 如果认为冗余，否则 false
     */
    private fun isRedundant(childNode: AccessibilityNodeInfo, childText: String): Boolean {
        var parent = childNode.parent
        var distance = 0
        while (parent != null && distance < 3) { // 限制向上查找的层级，避免过度去重
            val parentText = getDescription(parent).clean()
            
            // 规则一：严格匹配（适用于B站类同义重复）
            if (parentText.isNotBlank() && childText.isNotBlank()) {
                // 清理后完全相同，则认为是冗余
                if (parentText == childText) {
                    parent.recycle()
                    return true
                }
            }
            // 规则二：父节点包含了子节点的文本，且父节点不是摘要。通常意味着子节点的文本已经被父节点读过了。
            // 注意：不要在父节点文本太短时进行包含匹配，容易误杀（比如父节点叫"天气"，子节点叫"天"，这不叫冗余）
            if (parentText.isNotBlank() && childText.isNotBlank() && parentText.length > childText.length && parentText.contains(childText)) {
                if (!isProbablySummary(parentText)) {
                     parent.recycle()
                     return true // 父节点包含子节点文本，认为子节点冗余（避免重复读）
                }
            }
            parent = parent.parent
            distance++
        }
        return false
    }
    /**
     * 判断一段文本是否像内容摘要
     */
    private fun isProbablySummary(text: String): Boolean {
        // 检查文本中是否包含常见的摘要模式
        return text.contains(':') || // "张三: 你好啊"
                text.contains('@') || // "@全体成员"
                text.contains('[') || // "[图片]"
                text.contains(']') ||
                text.contains("表情") ||
                text.contains("条未读")
    }
    private fun getRole(node: AccessibilityNodeInfo): String {
        val className = node.className?.toString() ?: return ""
        return when {
            className.contains("Button", ignoreCase = true) -> "按钮"
            className.contains("CheckBox", ignoreCase = true) -> "复选框"
            className.contains("RadioButton", ignoreCase = true) -> "单选按钮"
            className.contains("EditText", ignoreCase = true) -> "输入框"
            className.contains("Spinner", ignoreCase = true) -> "下拉列表"
            className.contains("ImageButton", ignoreCase = true) -> "图片按钮"
            className.contains("SeekBar", ignoreCase = true) || className.contains("Slider", ignoreCase = true) -> "滑块"
            className.contains("Cell", ignoreCase = true) -> "条目"
            className.contains("Item", ignoreCase = true) -> "项目"
            className.contains("Card", ignoreCase = true) -> "卡片"
            !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank() -> ""
            node.isClickable -> "可点击项"
            className.contains("Image", ignoreCase = true) -> "图片"
            else -> ""
        }.clean()
    }
    private fun getState(node: AccessibilityNodeInfo): String {
        val states = mutableListOf<String>()
        if (node.isChecked) {
            states.add(if (node.className?.toString()?.contains("RadioButton", ignoreCase = true) == true) "已选中" else "已勾选")
        }
        if (!node.isEnabled) states.add("已禁用")
        if (node.isSelected) states.add("已选择")
        if (node.isAccessibilityFocused) states.add("已聚焦")
        return states.joinToString(", ")
    }
    private fun getDescription(node: AccessibilityNodeInfo): String {
        fun isValidText(text: String?): Boolean {
            return !text.isNullOrBlank() && text.trim() != "null"
        }
        node.contentDescription?.toString()?.let { if (isValidText(it)) return it.clean() }
        node.text?.toString()?.let { if (isValidText(it)) return it.clean() }
        node.hintText?.toString()?.let { if (isValidText(it)) return it.clean() }
        return ""
    }
    private fun String.clean(): String {
        return this.trim()
            .replace(Regex("[,，、：:;；]"), "")
            .replace(Regex("^(按钮|卡片|选项|可点击项|条目|项目)$"), "")
    }
}
