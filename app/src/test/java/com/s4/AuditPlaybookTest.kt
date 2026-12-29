/*
 * Copyright (C) 2026 The S4 project contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.s4

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** #97: the self-check of the audit playbook prints real mistakes only, also under strict shell options. */
class AuditPlaybookTest {

    private val root: File = listOf(File("."), File("..")).first { File(it, "settings.gradle.kts").isFile }
    private val playbook = File(root, "docs/auditing-s4-defensive.md")

    /** The bash blocks of section 4 (the functions) and section 9 (the self-check), as the file holds them. */
    private val selfCheck: String = playbook.readText().split(Regex("(?m)^## "))
        .filter { it.startsWith("4. ") || it.startsWith("9. ") }
        .flatMap { section -> Regex("(?ms)^```bash\n(.*?)^```$").findAll(section).map { it.groupValues[1] } }
        .joinToString("")

    private fun run(script: String, vararg options: String): Pair<Int, String> {
        val process = ProcessBuilder("bash", *options, "-c", script)
            .directory(root).redirectErrorStream(true)
            .apply { environment()["COMMIT"] = "HEAD" }
            .start()
        val output = process.inputStream.bufferedReader().readText()
        return process.waitFor() to output
    }

    @Test
    fun selfCheckPrintsRealMistakesOnly() {
        for (options in listOf(emptyArray(), arrayOf("-o", "pipefail"), arrayOf("-eo", "pipefail"))) {
            assertEquals("bash ${options.joinToString(" ")}", 0 to "", run(selfCheck, *options))
        }

        // A copy with a test and a search that do not exist: both are still reported.
        val copy = File.createTempFile("playbook", ".md", File(root, "build").apply { mkdirs() })
        try {
            copy.writeText(
                playbook.readText().replace(
                    "\n## 6.",
                    "\n| XXX-01 | Test | x | `NoSuchTest` |\n| XXX-02 | Guard | x | Search `no-such-search` |\n\n## 6.",
                ),
            )
            val assignment = "P=docs/auditing-s4-defensive.md"
            assertTrue("the self-check sets $assignment", assignment in selfCheck)
            val (_, output) = run(selfCheck.replace(assignment, "P='${copy.absolutePath}'"), "-eo", "pipefail")
            assertTrue(output, "no such test: NoSuchTest" in output)
            assertTrue(output, "no such search: no-such-search" in output)
        } finally {
            copy.delete()
        }
    }
}
