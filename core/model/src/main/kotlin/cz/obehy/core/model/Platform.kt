package cz.obehy.core.model

/** A platform as a station board writes it, with the [sector] the train stops in: `2/3J`, `2 B-D`. */
fun platformName(
    platform: String?,
    sector: String?,
): String? =
    when {
        platform == null || sector == null -> platform
        sector.length == 1 -> platform + sector
        else -> "$platform $sector"
    }

/**
 * Whether [now] is another platform than the [planned] one. One may name the platform and track (`2/3`)
 * where the other names only either (`3`): that's no change.
 */
fun platformChanged(
    planned: String?,
    now: String?,
): Boolean {
    if (planned == null || now == null || planned == now) return false
    val plannedParts = planned.split('/')
    val nowParts = now.split('/')
    return when {
        plannedParts.size == nowParts.size -> true
        plannedParts.size == 1 -> planned !in nowParts
        nowParts.size == 1 -> now !in plannedParts
        else -> true
    }
}
