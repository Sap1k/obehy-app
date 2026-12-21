package cz.obehy.feature.onboarding

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The libraries in the app, as the AboutLibraries plugin writes them. */
@Serializable
internal class LibraryList(
    val libraries: List<Library>,
)

@Serializable
internal class Library(
    val uniqueId: String,
    val name: String,
    val developers: List<Developer> = emptyList(),
    val organization: Developer? = null,
    val licenses: List<String> = emptyList(),
) {
    val group get() = uniqueId.substringBefore(':')
}

@Serializable
internal class Developer(
    val name: String? = null,
)

/** One author's libraries under one licence; [notice] names its text in the assets:
 * their own, or the one Apache's always has. */
internal data class Credit(
    val author: String,
    val libraries: List<String>,
    val licence: String,
    val notice: String,
)

private val format = Json { ignoreUnknownKeys = true }

internal fun libraryList(json: String): LibraryList = format.decodeFromString(json)

/** The libraries by author, the authors of the most first. */
internal fun LibraryList.credits(): List<Credit> =
    libraries
        .groupBy { library ->
            // Of the licences a library offers, the one most of the others have.
            val licence = if (APACHE in library.licenses) APACHE else library.licenses.firstOrNull().orEmpty()
            Triple(library.author(), licence, if (licence == APACHE) APACHE else library.group)
        }.map { (key, by) ->
            val (author, licence, notice) = key
            Credit(author, by.map { it.name }.distinct().sortedBy { it.lowercase() }, licence, notice)
        }.sortedWith(compareByDescending<Credit> { it.libraries.size }.thenBy { it.author })

/** Whose the library is: the larger authors sign their libraries in several ways. */
private fun Library.author(): String =
    authors.firstNotNullOfOrNull { (prefix, author) -> author.takeIf { group.startsWith(prefix) } }
        ?: organization?.name
        ?: developers.mapNotNull { it.name }.joinToString().ifEmpty { name }

private val authors =
    listOf(
        "androidx." to "The Android Open Source Project",
        "org.jetbrains" to "JetBrains",
        "io.ktor" to "JetBrains",
        "com.google." to "Google",
        "org.maplibre." to "MapLibre",
    )

/** A licence's text as paragraphs for a narrow screen: the lines broken for a wide one joined again. */
internal fun paragraphs(text: String): List<String> =
    text
        .lineSequence()
        .filterNot { it.trim().startsWith("```") }
        .joinToString("\n") { it.trim() }
        .split(Regex("\n{2,}"))
        .map { it.trim().replace(brokenLine, " ") }
        .filter { it.isNotEmpty() }

private val brokenLine = Regex("""\n(?![-*#]|\d+\.|Copyright)""")

private const val APACHE = "Apache-2.0"
