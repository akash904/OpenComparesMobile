package com.opencompares.android.ui

/*
 * Which screen Back returns to. The screens are the chat (home), the sites grid, and one
 * site full screen, written as SCREEN_FULL + its key.
 */

const val SCREEN_CHAT = "chat"
const val SCREEN_GRID = "grid"
const val SCREEN_FULL = "full:"

/**
 * The screens Back goes through after a move [from] one screen [to] another, newest last.
 *
 * - Reaching the chat clears it: the chat is home, and Back there leaves the app.
 * - Reaching a screen already in [stack] goes back to that point, so moving between the grid
 *   and a site doesn't pile up steps (grid → site → grid, then Back, is the chat).
 * - Otherwise the screen left behind is added.
 */
fun backStackAfter(stack: List<String>, from: String, to: String): List<String> {
    if (to == SCREEN_CHAT) return emptyList()
    val earlier = stack.indexOf(to)
    if (earlier >= 0) return stack.subList(0, earlier)
    return (stack + from).takeLast(MAX_BACK_STEPS)
}

/** More would never be walked back through. */
private const val MAX_BACK_STEPS = 8
