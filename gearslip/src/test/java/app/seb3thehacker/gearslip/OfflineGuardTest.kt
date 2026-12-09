package app.seb3thehacker.gearslip

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fails when network code, or the INTERNET permission, comes back into the offline build.
 * Reads the sources, so it needs no device and runs with the other unit tests. The same rules
 * run on the built APK in scripts/check-offline.sh.
 */
class OfflineGuardTest {

    private val module: File = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "src/main") }.firstOrNull { File(it, "AndroidManifest.xml").isFile }?.parentFile?.parentFile
        ?: File("gearslip").absoluteFile

    private fun main(path: String) = File(module, "src/main/$path")

    private val sources: List<File> get() =
        main("java").walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()

    private fun rel(f: File) = f.relativeTo(main("java")).path.replace(File.separatorChar, '/')

    /** Code that opens a connection to a web address or an update, outside the one gate. */
    private val forbidden = listOf(
        "openConnection(", "openStream(", "HttpsURLConnection", "okhttp", "java.net.http", "DownloadManager",
        "PackageInstaller", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION",
        "api.github.com", "InetAddress.getByName(",
    )

    /** Only the Wi-Fi link to the car opens sockets, and the offline flavor never starts it. */
    private val socketAllowed = setOf("wireless/WirelessLink.kt")

    @Test fun `the main manifest has no internet or installer permission`() {
        val manifest = main("AndroidManifest.xml").readText().replace(Regex("(?s)<!--.*?-->"), "")
        listOf("android.permission.INTERNET", "REQUEST_INSTALL_PACKAGES", "UPDATE_PACKAGES_WITHOUT_USER_ACTION").forEach {
            assertTrue("$it must not be in src/main/AndroidManifest.xml; only the online flavor may add INTERNET", it !in manifest)
        }
    }

    @Test fun `no flavor other than online declares internet`() {
        val srcDir = File(module, "src")
        srcDir.listFiles { f -> f.isDirectory && f.name != "online" }!!.forEach { dir ->
            val m = File(dir, "AndroidManifest.xml")
            if (dir.name != "main" && m.isFile) assertTrue("${m.path} must not ask for INTERNET", "permission.INTERNET" !in m.readText())
        }
        assertTrue("the online flavor adds INTERNET", "permission.INTERNET" in File(srcDir, "online/AndroidManifest.xml").readText())
    }

    @Test fun `web addresses are only opened through Net`() {
        val offenders = sources.filter { rel(it) != "Net.kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val code = line.trim()
                if (code.startsWith("//") || code.startsWith("*") || code.startsWith("/*")) return@mapIndexedNotNull null
                forbidden.firstOrNull { it in code }?.let { "${rel(f)}:${i + 1} uses $it" }
            }
        }
        assertEquals("Use Net.open, and keep the offline build free of network code:\n" + offenders.joinToString("\n"), emptyList<String>(), offenders)
    }

    @Test fun `plain sockets stay in the wireless link`() {
        val offenders = sources.filter { rel(it) !in socketAllowed && rel(it) != "Net.kt" }.filter { f ->
            f.readLines().any { l ->
                val code = l.trim()
                !code.startsWith("//") && !code.startsWith("*") && Regex("""\b(java\.net\.)?(Server)?Socket\(""").containsMatchIn(code) && "Bluetooth" !in code
            }
        }.map { rel(it) }
        assertEquals("Sockets belong in wireless/WirelessLink.kt only", emptyList<String>(), offenders)
    }

    @Test fun `the updater is gone`() {
        assertTrue("src/main/java/.../update must not come back", !File(main("java/app/seb3thehacker/gearslip"), "update").exists())
    }
}
