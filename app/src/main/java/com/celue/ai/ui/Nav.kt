package com.celue.ai.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

sealed interface Route {
    /** 抽屉里的一级页面。 */
    val topLevel: Boolean get() = false

    data object Chat : Route { override val topLevel = true }
    data object Draws : Route { override val topLevel = true }
    data class DrawHistory(val code: String) : Route
    data object Strategies : Route { override val topLevel = true }
    data object Predictions : Route { override val topLevel = true }
    data class StrategyDetail(val id: Long) : Route
    data class StrategyEdit(val id: Long?) : Route
    data class StrategyReviews(val id: Long) : Route
    data class StrategyChanges(val id: Long) : Route
    data class ReviewDetail(val id: Long) : Route
    data object Vendors : Route
    data class VendorEdit(val id: String) : Route
    data object Settings : Route
    data object Logs : Route
    /** 组件预览页，只给 debug 包测试入口用。 */
    data object Gallery : Route
}

enum class NavDir { PUSH, POP, SWAP }

/** 简单的回退栈：一级页面之间是替换，子页面是压栈。 */
@Stable
class Nav {
    val stack = mutableStateListOf<Route>(Route.Chat)
    var dir by mutableStateOf(NavDir.SWAP)
        private set

    val top: Route get() = stack.last()

    fun toTop(r: Route) {
        if (top == r) return
        dir = NavDir.SWAP
        stack.clear()
        stack += Route.Chat
        if (r != Route.Chat) stack += r
    }

    fun push(r: Route) {
        dir = NavDir.PUSH
        stack += r
    }

    fun pop(): Boolean {
        if (stack.size <= 1) return false
        dir = if (stack.last().topLevel) NavDir.SWAP else NavDir.POP
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** 弹到某个页面为止（用于保存后返回列表）。 */
    fun popTo(predicate: (Route) -> Boolean) {
        dir = NavDir.POP
        while (stack.size > 1 && !predicate(stack.last())) stack.removeAt(stack.lastIndex)
    }
}
