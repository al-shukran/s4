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
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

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

    /** Jobs wait for a macOS runner far longer than for a Linux one, and nothing here needs one. A mention anywhere counts, so matrix entries do too. */
    @Test
    fun noWorkflowNamesAMacosRunner() {
        val offenders = File(root, ".github/workflows").listFiles()!!.filter { it.extension in setOf("yml", "yaml") }
            .flatMap { file ->
                file.readLines().mapIndexedNotNull { i, line ->
                    val code = line.replace(Regex("""(^|\s)#.*"""), "")
                    if (code.contains("macos", ignoreCase = true)) "${file.name}:${i + 1}: ${line.trim()}" else null
                }
            }
        assertTrue("Run every job on Linux:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /** A skip that exits 0 looks like passing native tests, so an unsupported host must fail. */
    @Test
    fun nativeHostScriptsFailOnAnUnsupportedHost() {
        // Under build/: the system temp directory may not allow running the stub.
        val dir = java.nio.file.Files.createTempDirectory(File(root, "build").apply { mkdirs() }.toPath(), "uname").toFile()
        try {
            File(dir, "uname").apply {
                writeText("#!/bin/sh\necho FreeBSD\n")
                setExecutable(true)
            }
            for (script in listOf("build-host.sh", "native-test.sh")) {
                val process = ProcessBuilder("bash", File(root, "tools/host-jni/$script").path, File(dir, "out").path)
                    .apply { environment()["PATH"] = dir.absolutePath + File.pathSeparator + System.getenv("PATH") }
                    .redirectErrorStream(true).start()
                val output = process.inputStream.bufferedReader().readText()
                assertTrue("$script must fail:\n$output", process.waitFor() != 0 && "needs macOS or Linux, not FreeBSD" in output)
            }
        } finally {
            dir.deleteRecursively()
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
                    writeText("#!/bin/sh\necho \"package: com.s4\"\necho \"$line name='android.permission.INTERNET'\"\n")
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

    /** The release check's list, applied to the source manifests of every shipped source set. */
    @Test
    fun manifestsRequestOnlyThePermissionsTheReleaseCheckAllows() {
        val script = File(root, "tools/release/verify-release.sh").readText()
        val list = Regex("""(?ms)^ALLOWED_PERMISSIONS=\(\n(.*?)^\)""").find(script)?.groupValues?.get(1)
        val allowed = list.orEmpty().split(Regex("""\s+""")).filter { it.isNotEmpty() }.toSet()
        assertTrue("ALLOWED_PERMISSIONS must be readable from verify-release.sh", allowed.isNotEmpty())

        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        val requested = File(root, "app/src").listFiles()!!
            .filterNot { it.name.startsWith("test") || it.name.startsWith("androidTest") }
            .map { File(it, "AndroidManifest.xml") }.filter { it.isFile }
            .flatMap { manifest ->
                val elements = factory.newDocumentBuilder().parse(manifest).getElementsByTagName("*")
                (0 until elements.length).map { elements.item(it) as Element }
                    .filter { it.tagName == "uses-permission" || it.tagName.startsWith("uses-permission-sdk-") }
                    .map { it.getAttributeNS("http://schemas.android.com/apk/res/android", "name") }
            }
        assertTrue("no permission request found, so the manifests were not read", requested.isNotEmpty())
        val unexpected = requested.filterNot { it in allowed }
        assertTrue("permissions outside ALLOWED_PERMISSIONS: $unexpected", unexpected.isEmpty())
    }

    @Test
    fun releaseApkNamesItsCommitAndKey() {
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:name=\"com.s4.source_commit\""))
        val cert = File(root, "tools/release/signing-cert.sha256").readText().trim()
        assertTrue("pinned release certificate SHA-256", Regex("^[0-9a-f]{64}$").matches(cert))
        assertTrue(File(root, "tools/release/verify-release.sh").canExecute())
    }

    private val releaseKey: String
        get() = File(root, "tools/release/signing-cert.sha256").readText().trim()

    private fun signers(vararg digests: String): String =
        digests.mapIndexed { i, d -> "echo \"Signer #${i + 1} certificate SHA-256 digest: $d\"" }.joinToString("\n")

    /**
     * Runs verify-release.sh on a fake APK. The stub aapt reports one allowed
     * permission and the manifest commit given (none when null); the stub
     * apksigner runs [apksigner] as its shell body.
     */
    private fun runVerify(commit: String?, apksigner: String): String {
        val tools = java.nio.file.Files.createTempDirectory(File(root, "build").apply { mkdirs() }.toPath(), "build-tools").toFile()
        try {
            val commitXml = if (commit == null) "" else
                "    A: android:name(0x01010003)=\"com.s4.source_commit\" (Raw: \"com.s4.source_commit\")\n" +
                    "    A: android:value(0x01010024)=\"$commit\" (Raw: \"$commit\")\n"
            File(tools, "aapt").apply {
                writeText(
                    "#!/bin/sh\n" +
                        "if [ \"\$2\" = permissions ]; then\n" +
                        "  echo \"package: com.s4\"\n" +
                        "  echo \"uses-permission: name='android.permission.RECEIVE_BOOT_COMPLETED'\"\n" +
                        "else\n" +
                        "  cat <<'XML'\n" + commitXml + "XML\n" +
                        "fi\n",
                )
                setExecutable(true)
            }
            File(tools, "apksigner").apply {
                writeText("#!/bin/sh\n$apksigner\n")
                setExecutable(true)
            }
            val process = ProcessBuilder("bash", File(root, "tools/release/verify-release.sh").path, "app.apk", tools.path)
                .redirectErrorStream(true).start()
            return process.inputStream.bufferedReader().readText()
        } finally {
            tools.deleteRecursively()
        }
    }

    /** #25: an APK whose signature does not verify is rejected. */
    @Test
    fun releaseCheckRejectsAnUnverifiedSignature() {
        val output = runVerify(commit = null, apksigner = "exit 1")
        assertTrue("an APK whose signature does not verify must fail:\n$output", "the APK signature does not verify" in output)
    }

    /** #25: the only signer must be the S4 release key. */
    @Test
    fun releaseCheckRejectsAnotherSigner() {
        val output = runVerify(commit = null, apksigner = signers("ab".repeat(32)))
        assertTrue("a signer other than the S4 release key must fail:\n$output", "is not the S4 release key" in output)
    }

    /** #25: an APK with two signers is rejected. */
    @Test
    fun releaseCheckRejectsSeveralSigners() {
        val output = runVerify(commit = null, apksigner = signers(releaseKey, "ab".repeat(32)))
        assertTrue("an APK with two signers must fail:\n$output", "expected exactly one signer" in output)
    }

    /** #30: an APK that names no source commit is rejected. */
    @Test
    fun releaseCheckRejectsAnApkWithoutSourceCommit() {
        val output = runVerify(commit = null, apksigner = signers(releaseKey))
        assertTrue("an APK that names no commit must fail:\n$output", "names no source commit" in output)
    }

    /** #30: an APK built from another commit than the checkout is rejected. */
    @Test
    fun releaseCheckRejectsAnotherCommit() {
        val output = runVerify(commit = "0".repeat(40), apksigner = signers(releaseKey))
        assertTrue("an APK built from another commit must fail:\n$output", "was built from" in output)
    }

    /** #25, #30: the release workflow runs the check on the APK before it publishes. */
    @Test
    fun releaseWorkflowRunsTheCheck() {
        val workflow = File(root, ".github/workflows/release.yml").readText()
        assertTrue(
            "release.yml must run verify-release.sh on the APK",
            workflow.contains("tools/release/verify-release.sh \"\$apk\""),
        )
    }

    /** #30: the release workflow compares the signer with the previous release's signer. */
    @Test
    fun releaseWorkflowComparesTheSignerWithThePreviousRelease() {
        val workflow = File(root, ".github/workflows/release.yml").readText()
        assertTrue(
            "release.yml must compare the signer with the previous release",
            workflow.contains("[[ -n \"\$old\" && \"\$old\" == \"\$new\" ]]"),
        )
    }

    /** #30: the APK's source commit is the checkout's commit, set from the build. */
    @Test
    fun apkCommitIsSetFromTheBuild() {
        val gradle = File(root, "app/build.gradle.kts").readText()
        assertTrue(
            "app/build.gradle.kts must set the sourceCommit placeholder from the checkout",
            gradle.contains("manifestPlaceholders[\"sourceCommit\"] = sourceCommit.get()"),
        )
    }
}
