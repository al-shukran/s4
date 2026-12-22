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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source guards for the native code. A removed wipe, a restored Shamir JNI
 * facade or a printed share word changes no JVM result, so these read the sources.
 */
class NativeSourceGuardsTest {

    private val cpp: File =
        listOf(File("src/main/cpp"), File("app/src/main/cpp")).first { it.isDirectory }

    /**
     * #19: each secret buffer is wiped. A statement must appear at least the
     * given number of times, so removing one of two identical wipes is caught.
     * Update the list when a wipe moves.
     */
    @Test
    fun secretBuffersAreWipedAfterUse() {
        val wipes = mapOf(
            "bc-slip39/encrypt.c" to mapOf(
                "memzero(saltr, sizeof(saltr));" to 1,
            ),
            "bc-shamir/shamir.c" to mapOf(
                "memzero(secret, share_length);" to 1,
            ),
            "bc-slip39/mnemonics.c" to mapOf(
                "memzero(member_shares, sizeof(member_shares));" to 1,
                "memzero(encrypted_master_secret, sizeof(encrypted_master_secret));" to 1,
                "memzero(group_shares, sizeof(group_shares));" to 1,
                "memzero(shards,sizeof(shards));" to 2,
                "memzero(group_secrets, sizeof(group_secrets));" to 1,
                "memzero(master, sizeof(master));" to 1,
                "memzero(temp, sizeof(temp));" to 2,
            ),
            "slip39_jni.cpp" to mapOf(
                "WipeOnExit bufWipe{buf, sizeof(buf)};" to 1,
                "WipeOnExit secretWipe{secret.data(), secret.size()};" to 2,
                "WipeOnExit mnemonicsWipe{mnemonics.data(), mnemonics.size() * sizeof(uint16_t)};" to 1,
                "memzero(words.data(), words.size() * sizeof(uint16_t));" to 2,
                "WipeOnExit passWipe{pass.data(), pass.size()};" to 1,
                "WipeOnExit saltWipe{salt.data(), salt.size()};" to 1,
            ),
        )
        val missing = wipes.flatMap { (file, statements) ->
            val lines = File(cpp, file).readLines().map { it.trim() }
            statements.mapNotNull { (statement, count) ->
                val found = lines.count { it == statement }
                if (found >= count) null else "$file: '$statement' found $found, expected $count"
            }
        }
        assertTrue("A secret buffer is not wiped:\n" + missing.joinToString("\n"), missing.isEmpty())
    }

    /** #20: the Shamir JNI facade, its Kotlin class and its CMake target stay removed. */
    @Test
    fun theShamirJniFacadeStaysRemoved() {
        val cmake = File(cpp, "CMakeLists.txt").readText()
        assertFalse("CMakeLists.txt must not build shamir_jni", cmake.contains("shamir_jni"))
        assertFalse("shamir_jni.cpp must not exist", File(cpp, "shamir_jni.cpp").exists())
        val java = File(cpp.parentFile, "java")
        val shamirClasses = java.walkTopDown().filter { it.isFile && it.name.startsWith("Shamir") }.toList()
        assertTrue("no Shamir Kotlin class may exist: $shamirClasses", shamirClasses.isEmpty())
        assertFalse(
            "no Kotlin code may declare the native Shamir entry points",
            java.walkTopDown().filter { it.extension == "kt" }.any { it.readText().contains("nativeSplit") },
        )
    }

    /** #21: vendored code writes no text; an invalid share word is an error code, not a printed line. */
    @Test
    fun vendoredCodeDoesNotPrint() {
        val printing = Regex("""(?<!\w)(printf|puts|putchar)\s*\(|fprintf\s*\(\s*stdout""")
        val offenders = listOf("bc-slip39", "bc-shamir", "bc-crypto-base").flatMap { dir ->
            File(cpp, dir).walkTopDown().filter { it.isFile && (it.extension == "c" || it.extension == "h") }.toList()
        }.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                if (printing.containsMatchIn(line)) "${file.name}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertTrue("vendored code must not print:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }
}
