package io.github.kuddev.pebrel.terminal

/** Inclusive desktop buffer rows, before the phone's optional line wrapping. */
data class TerminalViewport(val first: Long, val last: Long, val following: Boolean)
