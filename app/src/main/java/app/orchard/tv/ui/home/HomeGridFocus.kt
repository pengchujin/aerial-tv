package app.orchard.tv.ui.home

/** The app indices reached by pressing left or right from a tile in Home's grid. */
internal data class HomeGridFocusTargets(val left: Int, val right: Int)

/**
 * Keeps horizontal navigation in the app grid ordered by rows. Row ends continue at the next
 * row's beginning, and the first and last apps wrap around. Vertical focus search is unchanged.
 */
internal fun homeGridFocusTargets(index: Int, itemCount: Int, columns: Int): HomeGridFocusTargets {
    require(itemCount > 0) { "The app grid must contain at least one item" }
    require(columns > 0) { "The app grid must have at least one column" }
    require(index in 0 until itemCount) { "The app index must be in the grid" }

    val column = index % columns
    val left = if (column == 0 && index == 0) itemCount - 1 else index - 1
    val right = if (index == itemCount - 1) 0 else index + 1
    return HomeGridFocusTargets(left, right)
}
