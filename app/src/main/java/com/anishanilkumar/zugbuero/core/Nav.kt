package com.anishanilkumar.zugbuero.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One tab's back stack, last on top. Small enough not to need a navigation library. */
class Nav<S>(private val root: S) {
    var stack by mutableStateOf(listOf(root))
        private set

    val top: S get() = stack.last()
    val atRoot: Boolean get() = stack.size == 1

    fun go(s: S) { stack = stack + s }
    fun back() { if (stack.size > 1) stack = stack.dropLast(1) }
    fun replace(s: S) { stack = stack.dropLast(1) + s }
    fun reset() { stack = listOf(root) }
}
