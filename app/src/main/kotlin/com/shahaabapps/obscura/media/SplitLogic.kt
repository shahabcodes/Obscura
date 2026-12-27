package com.shahaabapps.obscura.media

/**
 * How the split view shares the screen between two to four photos and videos, free of Android
 * so it can be unit-tested. The screen is cut in two by the main line, and each half is cut
 * again when it holds two. Every line can be dragged; each share is a fraction of its side.
 */
object SplitLogic {
    const val MIN_ITEMS = 2
    const val MAX_ITEMS = 4

    /** No pane is squeezed below this share of its side, so each stays visible and grabbable. */
    const val MIN_SHARE = 0.15f

    /** The share a pane gets when double-tapped to make it the main one. */
    const val FOCUS_SHARE = 0.75f

    /**
     * Where the main line sits ([main]) and where each half's own line sits ([first], [second]),
     * each the share the first part gets. [across] puts the main line across the screen, so the
     * halves are top and bottom; otherwise it runs down, and the halves are left and right.
     */
    data class Shares(val main: Float = 0.5f, val first: Float = 0.5f, val second: Float = 0.5f, val across: Boolean = false)

    /** How many panes each half holds for [count] items: two items one each, three 1 + 2, four 2 + 2. */
    fun halves(count: Int): Pair<Int, Int> = when (count.coerceIn(MIN_ITEMS, MAX_ITEMS)) {
        2 -> 1 to 1
        3 -> 1 to 2
        else -> 2 to 2
    }

    /** Which half, and which place in it (0 or 1), item [index] of [count] goes in. */
    fun place(count: Int, index: Int): Pair<Int, Int> {
        val (a, _) = halves(count)
        return if (index < a) 0 to index else 1 to (index - a)
    }

    fun clamp(share: Float): Float = share.coerceIn(MIN_SHARE, 1f - MIN_SHARE)

    /** Moves a line by [delta] of its side. */
    fun drag(share: Float, delta: Float): Float = clamp(share + delta)

    /**
     * Gives item [index] of [count] the most room: its half gets [FOCUS_SHARE] of the screen and,
     * if it shares that half, [FOCUS_SHARE] of the half. Focusing it again evens everything out.
     */
    fun focus(shares: Shares, count: Int, index: Int): Shares {
        val focused = focused(shares.across, count, index)
        return if (area(shares, count, index) >= area(focused, count, index) - 0.001f) Shares(across = shares.across) else focused
    }

    private fun focused(across: Boolean, count: Int, index: Int): Shares {
        val (half, at) = place(count, index)
        val (a, b) = halves(count)
        val inHalf = if (half == 0) a else b
        val main = if (half == 0) FOCUS_SHARE else 1f - FOCUS_SHARE
        val split = if (at == 0) FOCUS_SHARE else 1f - FOCUS_SHARE
        return Shares(
            main = main,
            first = if (half == 0 && inHalf == 2) split else 0.5f,
            second = if (half == 1 && inHalf == 2) split else 0.5f,
            across = across,
        )
    }

    /** The share of the whole screen item [index] of [count] has. */
    fun area(shares: Shares, count: Int, index: Int): Float {
        val (half, at) = place(count, index)
        val (a, b) = halves(count)
        val halfShare = if (half == 0) shares.main else 1f - shares.main
        val inHalf = if (half == 0) a else b
        if (inHalf == 1) return halfShare
        val line = if (half == 0) shares.first else shares.second
        return halfShare * if (at == 0) line else 1f - line
    }

    /** The items the split view can show: photos, GIFs and videos, two to four of them. */
    fun canShow(kinds: List<com.shahaabapps.obscura.vault.FileKind>): Boolean =
        kinds.size in MIN_ITEMS..MAX_ITEMS && kinds.all {
            it == com.shahaabapps.obscura.vault.FileKind.PHOTO ||
                it == com.shahaabapps.obscura.vault.FileKind.VIDEO ||
                it == com.shahaabapps.obscura.vault.FileKind.GIF
        }
}
