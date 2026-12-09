package cz.obehy.core.model

/**
 * A design question still open: one thing built several ways, to be tried side by side. Debug and profile
 * builds pick the variant in Settings; everyone else gets the first of [variants]. Delete an entry, and the
 * variants that lost, once its question is settled.
 * None is open now.
 */
enum class Experiment(
    val variants: List<String>,
)
