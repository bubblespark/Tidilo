package me.bubblespark.tidilo.data.licenses

import java.io.File
import me.bubblespark.tidilo.data.keywordmodel.PREVIOUS_KEYWORD_MODEL
import me.bubblespark.tidilo.data.keywordmodel.WANTED_KEYWORD_MODEL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesTest {
    private val entries = listOf(TIDILO_LICENSE, KEYWORD_MODEL_LICENSE) + LIBRARY_LICENSES
    private val assets = listOf("src", "app/src").map { File("$it/main/assets") }.first(File::exists)

    /** The build copies LICENSE from the root of the repository. */
    private fun read(name: String) =
        (if (name == "LICENSE") listOf(File("../$name"), File(name)).first(File::exists) else File(assets, name)).readText()

    private val words = Regex("\\s+")

    @Test fun everyEntryHasText() {
        for (entry in entries) {
            assertTrue(entry.name, entry.files.isNotEmpty())
            for (file in entry.files) assertTrue("${entry.name}: $file", licenseParagraphs(read(file)).isNotEmpty())
        }
    }

    @Test fun everyTextBelongsToAnEntry() = assertEquals(
        File(assets, "licenses").list()!!.map { "licenses/$it" }.toSet(),
        entries.flatMap { it.files }.toSet() - "LICENSE"
    )

    @Test fun librariesAreSortedAndEntriesUnique() {
        val names = LIBRARY_LICENSES.map { it.name }
        assertEquals(names.sortedBy { it.lowercase() }, names)
        assertEquals(entries.size, entries.map { it.name }.toSet().size)
    }

    @Test fun noticeCoversEveryModelInUse() {
        val notice = read("licenses/keyword-model-NOTICE.md")
        for (model in listOfNotNull(WANTED_KEYWORD_MODEL, PREVIOUS_KEYWORD_MODEL)) {
            assertTrue("Model ${model.number}", "tidilo-keyword-model-v${model.number}.onnx" in notice)
        }
    }

    @Test fun paragraphsKeepEveryWord() {
        for (file in entries.flatMap { it.files }.toSet()) {
            val text = read(file)
            assertEquals(file, text.trim().split(words), licenseParagraphs(text).joinToString(" ").split(words))
        }
    }

    @Test fun paragraphsJoinOnlyWrappedLines() {
        val text = """
            |                              Some License
            |                        Version 2.0, January 2004
            |
            |   Permission is hereby granted, free of charge, to any person obtaining
            |   a copy of this software and the associated documentation files.
            |
            |Copyright (c) 2004-2010 The Trustees of a University and its Technology Corporation
            |Copyright (c) 2011 Somebody
            |
            |* Redistributions of source code must retain the above copyright notice, this
            |  list of conditions and the following disclaimer.
            |* Redistributions in binary form must reproduce the above copyright notice, too.
            |* Neither name is used.
            |
            |======================================================================
            |==  NOTICE file corresponding to the section 4 d of                 ==
        """.trimMargin()
        val expected = listOf(
            "Some License\nVersion 2.0, January 2004",
            "Permission is hereby granted, free of charge, to any person obtaining a copy of this software and the associated documentation files.",
            "Copyright (c) 2004-2010 The Trustees of a University and its Technology Corporation\nCopyright (c) 2011 Somebody",
            "* Redistributions of source code must retain the above copyright notice, this list of conditions and the following disclaimer.\n" +
                "* Redistributions in binary form must reproduce the above copyright notice, too.\n* Neither name is used.",
            "======================================================================\n" +
                "==  NOTICE file corresponding to the section 4 d of                 =="
        )
        assertEquals(expected, licenseParagraphs(text))
        assertEquals(expected, licenseParagraphs(text.replace("\n", "\r\n")))
    }

    @Test fun paragraphsKeepNumberedPoints() = assertEquals(
        listOf("(a) You must give any other recipients of the Work or Derivative Works a copy;\n(b) You must cause any files\n1. Definitions."),
        licenseParagraphs("(a) You must give any other recipients of the Work or Derivative\nWorks a copy;\n(b) You must cause any files\n1. Definitions.")
    )
}
