package cz.obehy.core.model

/**
 * A design question still open: one thing built several ways, to be tried side by side. Debug and profile
 * builds pick the variant in Settings; everyone else gets the first of [variants]. Delete an entry, and the
 * variants that lost, once its question is settled.
 */
enum class Experiment(
    val variants: List<String>,
) {
    /** Swapping one ride of a journey for an earlier or later one by swiping it. */
    AlternativesSwipe(listOf("A", "B", "C")),

    /** How a trip's past delays are drawn. */
    DelayHistory(listOf("A", "B", "C")),

    /** The picture a journey is shared as. */
    ShareCard(listOf("A", "B", "C")),
}
