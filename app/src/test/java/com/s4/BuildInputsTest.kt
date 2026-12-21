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

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * #25, #30: every build input is pinned by hash, and a release APK can be tied
 * to its commit and signing key.
 */
class BuildInputsTest {

    private val root: File = listOf(File("."), File("..")).first { File(it, "settings.gradle.kts").isFile }

    @Test
    fun workflowActionsArePinnedToCommitShas() {
        val offenders = File(root, ".github/workflows").listFiles()!!.filter { it.extension in setOf("yml", "yaml") }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    val ref = Regex("""^\s*(?:-\s*)?uses:\s*(\S+)""").find(line)?.groupValues?.get(1)
                    if (ref != null && !ref.startsWith("./") && !Regex("""@[0-9a-f]{40}$""").containsMatchIn(ref)) {
                        "${file.name}:${i + 1}: $ref"
                    } else null
                }
            }
        assertTrue("Pin every action to a full commit SHA:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    @Test
    fun checkoutsDoNotPersistCredentials() {
        File(root, ".github/workflows").listFiles()!!.filter { it.extension in setOf("yml", "yaml") }.forEach { file ->
            val text = file.readText()
            val checkouts = Regex("""uses: actions/checkout@""").findAll(text).count()
            val disabled = Regex("""persist-credentials: false""").findAll(text).count()
            assertTrue("${file.name}: every checkout sets persist-credentials: false", checkouts == disabled)
        }
    }

    @Test
    fun gradleDistributionIsChecksumPinned() {
        val props = File(root, "gradle/wrapper/gradle-wrapper.properties").readText()
        assertTrue(Regex("""(?m)^distributionSha256Sum=[0-9a-f]{64}$""").containsMatchIn(props))
    }

    @Test
    fun dependenciesAreVerified() {
        val metadata = File(root, "gradle/verification-metadata.xml")
        assertTrue("gradle/verification-metadata.xml must exist", metadata.isFile)
        val text = metadata.readText()
        assertTrue(text.contains("<verify-metadata>true</verify-metadata>"))
        assertTrue("checksums must be recorded", text.contains("<sha256 value="))
    }

    /** Native code maps the checkout, the NDK and the build directory to fixed paths, so a build at another path or SDK location gives the same APK. */
    @Test
    fun nativeCompilationHidesTheBuildPaths() {
        val cmake = File(root, "app/src/main/cpp/CMakeLists.txt").readText()
        for (dir in listOf("CMAKE_SOURCE_DIR", "CMAKE_ANDROID_NDK")) {
            assertTrue(
                "CMakeLists.txt must map \${$dir} (-ffile-prefix-map), or the APK depends on where the repository or the SDK is installed",
                cmake.contains("-ffile-prefix-map=\${$dir}=")
            )
        }
        assertTrue(
            "CMakeLists.txt must set -fdebug-compilation-dir, or the APK depends on the build directory",
            cmake.contains("-fdebug-compilation-dir=.")
        )
    }

    /** A stub aapt stands in for the APK: the check must see every way to request a permission. */
    @Test
    fun releaseCheckRejectsEveryKindOfPermissionRequest() {
        // Under build/: the system temp directory may not allow running the stub.
        val tools = java.nio.file.Files.createTempDirectory(File(root, "build").apply { mkdirs() }.toPath(), "build-tools").toFile()
        try {
            for (line in listOf("uses-permission:", "uses-permission-sdk-23:", "optional-permission:")) {
                File(tools, "aapt").apply {
                    writeText("#!/bin/sh\necho \"$line name='android.permission.INTERNET'\"\n")
                    setExecutable(true)
                }
                val process = ProcessBuilder("bash", File(root, "tools/release/verify-release.sh").path, "app.apk", tools.path)
                    .redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertTrue("$line must fail the check:\n$output", "unexpected permission android.permission.INTERNET" in output)
            }
        } finally {
            tools.deleteRecursively()
        }
    }

    @Test
    fun releaseApkNamesItsCommitAndKey() {
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\"com.s4.source_commit\""))
        val cert = File(root, "tools/release/signing-cert.sha256").readText().trim()
        assertTrue("pinned release certificate SHA-256", Regex("^[0-9a-f]{64}$").matches(cert))
        assertTrue(File(root, "tools/release/verify-release.sh").canExecute())
    }
}
