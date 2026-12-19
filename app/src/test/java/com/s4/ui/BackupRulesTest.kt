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

package com.s4.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** #24: no backup or transfer mode may carry app data off the phone. */
class BackupRulesTest {

    private val xmlDir: File =
        listOf(File("src/main/res/xml"), File("app/src/main/res/xml")).first { it.isDirectory }

    private val allDomains = setOf(
        "root", "file", "database", "sharedpref", "external",
        "device_root", "device_file", "device_database", "device_sharedpref",
    )

    private fun excludedDomains(section: Element): Set<String> {
        val excludes = section.getElementsByTagName("exclude")
        return (0 until excludes.length).map { excludes.item(it) as Element }
            .filter { it.getAttribute("path") == "." }
            .map { it.getAttribute("domain") }
            .toSet()
    }

    private fun parse(name: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(xmlDir, name)).documentElement

    @Test
    fun dataExtractionRulesExcludeEveryDomainFromCloudBackupAndDeviceTransfer() {
        val root = parse("data_extraction_rules.xml")
        for (mode in listOf("cloud-backup", "device-transfer")) {
            val sections = root.getElementsByTagName(mode)
            assertEquals("one <$mode> section", 1, sections.length)
            val section = sections.item(0) as Element
            assertEquals("<$mode> must include nothing", 0, section.getElementsByTagName("include").length)
            assertEquals("<$mode> must exclude every domain", allDomains, excludedDomains(section))
        }
    }

    @Test
    fun fullBackupContentExcludesEveryDomain() {
        val root = parse("backup_rules.xml")
        assertEquals(0, root.getElementsByTagName("include").length)
        assertEquals(allDomains, excludedDomains(root))
    }
}
