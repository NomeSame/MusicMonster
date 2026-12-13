package com.nomesame.musicmonster

import android.view.accessibility.AccessibilityNodeInfo

/** Read live native/Compose accessibility content, including Android24/30 virtual children. */
internal fun freshAccessibilityNodes(node: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
    if (node == null || !node.refresh()) return emptyList()
    return listOf(node) + (0 until node.childCount).flatMap { freshAccessibilityNodes(node.getChild(it)) }
}
