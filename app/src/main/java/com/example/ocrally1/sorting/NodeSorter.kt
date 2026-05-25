// 文件路径: app/src/main/java/com/example/ocrally1/sorting/NodeSorter.kt
package com.example.ocrally1.sorting
import com.example.ocrally1.model.SpeakableItem
import android.graphics.Rect
import kotlin.math.abs

/**
 * 节点排序器
 * 职责：对SpeakableItem列表进行排序，以符合视觉和逻辑的阅读习惯。
 */
object NodeSorter {
    fun sort(items: List<SpeakableItem>): List<SpeakableItem> {
        // 全局去重逻辑：如果两个节点的坐标高度重合且文本完全一致，保留面积更大的那个（通常是父节点）
        val deduplicated = mutableListOf<SpeakableItem>()
        for (item in items) {
            val duplicate = deduplicated.find { 
                it.getSpokenText() == item.getSpokenText() && 
                isBoundsOverlap(it, item) 
            }
            if (duplicate == null) {
                deduplicated.add(item)
            } else {
                // 如果发现重复文本且位置重叠，保留面积更大的那个节点
                if (getArea(item) > getArea(duplicate)) {
                    deduplicated.remove(duplicate)
                    deduplicated.add(item)
                }
            }
        }

        // 优化排序：类似 TalkBack，将屏幕划分为行（容差机制）
        // 允许同一行（Y坐标相差不大）的元素按 X 坐标从左到右排序
        // 增加行容差到 50，以应对图标下方的文字可能与下一排图标顶部靠得太近的情况
        val yTolerance = 50 // 50像素内的Y坐标差异被认为是同一行

        return deduplicated.sortedWith(Comparator { a, b ->
            val yDiff = a.bounds.top - b.bounds.top
            if (abs(yDiff) <= yTolerance) {
                // 同一行，按 X 坐标排序
                a.bounds.left.compareTo(b.bounds.left)
            } else {
                // 不同行，按 Y 坐标排序
                a.bounds.top.compareTo(b.bounds.top)
            }
        })
    }

    private fun isBoundsOverlap(a: SpeakableItem, b: SpeakableItem): Boolean {
        // 简单的相交检测容易误杀相邻的紧密元素（如桌面图标）
        // 应该判断是否是“严重重叠”或“包含”关系
        
        // 1. 完全包含
        if (a.bounds.contains(b.bounds) || b.bounds.contains(a.bounds)) {
            return true
        }
        
        // 2. 面积重叠度过高 (超过较小面积的 80%)
        if (Rect.intersects(a.bounds, b.bounds)) {
            val intersection = Rect(a.bounds)
            if (intersection.intersect(b.bounds)) {
                val intersectionArea = intersection.width() * intersection.height()
                val minArea = minOf(getArea(a), getArea(b))
                if (minArea > 0 && intersectionArea.toFloat() / minArea > 0.8f) {
                    return true
                }
            }
        }
        
        return false
    }

    private fun getArea(item: SpeakableItem): Int {
        return item.bounds.width() * item.bounds.height()
    }
}