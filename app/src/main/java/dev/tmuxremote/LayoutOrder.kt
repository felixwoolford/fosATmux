package dev.tmuxremote

/** Move the dragged window through its neighbors, preserving the order of the other windows. */
internal fun windowMoveSteps(order: List<String>, source: String, destination: String): List<String> {
    val from = order.indexOf(source)
    val to = order.indexOf(destination)
    if (from < 0 || to < 0 || from == to) return emptyList()
    return if (from < to) (from + 1..to).map(order::get) else (from - 1 downTo to).map(order::get)
}
