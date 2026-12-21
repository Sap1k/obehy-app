package cz.obehy.feature.onboarding

import org.junit.Assert.assertEquals
import org.junit.Test

class LicencesTest {
    @Test
    fun `an author's libraries are one credit, and all licences but Apache's have the library's own notice`() {
        val list =
            libraryList(
                """
                {"libraries": [
                  {"uniqueId": "io.ktor:ktor-io", "name": "ktor-io", "licenses": ["Apache-2.0"]},
                  {"uniqueId": "org.jetbrains.kotlin:stdlib", "name": "Stdlib", "licenses": ["Apache-2.0"]},
                  {"uniqueId": "org.slf4j:slf4j-api", "name": "SLF4J", "organization": {"name": "QOS.ch"},
                   "licenses": ["MIT"]},
                  {"uniqueId": "org.bytedeco:javacpp", "name": "JavaCPP", "developers": [{"name": "Samuel Audet"}],
                   "licenses": ["gpl", "Apache-2.0"], "tag": "x"}
                ]}
                """,
            )
        assertEquals(
            listOf(
                Credit("JetBrains", listOf("ktor-io", "Stdlib"), "Apache-2.0", "Apache-2.0"),
                Credit("QOS.ch", listOf("SLF4J"), "MIT", "org.slf4j"),
                Credit("Samuel Audet", listOf("JavaCPP"), "Apache-2.0", "Apache-2.0"),
            ),
            list.credits(),
        )
    }

    @Test
    fun `lines broken for a wide screen are joined, lists and copyrights are not`() {
        assertEquals(
            listOf("MIT License", "Copyright 2025 A\nCopyright 2020 B", "Permission is hereby granted", "- a\n- b"),
            paragraphs(
                "MIT License\n\n\nCopyright 2025 A\nCopyright 2020 B\n\nPermission is\n   hereby granted\n```\n\n- a\n- b\n",
            ),
        )
    }
}
