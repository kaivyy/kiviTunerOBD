package com.kaivylabs.kivitunerobd.navigation

/** Window width breakpoints separating smartphone, compact tablet, and cockpit layouts. */
enum class WindowWidthTier {
    COMPACT,
    MEDIUM,
    EXPANDED
}

fun windowWidthTierFor(widthDp: Int): WindowWidthTier = when {
    widthDp < 600 -> WindowWidthTier.COMPACT
    widthDp < 840 -> WindowWidthTier.MEDIUM
    else -> WindowWidthTier.EXPANDED
}
