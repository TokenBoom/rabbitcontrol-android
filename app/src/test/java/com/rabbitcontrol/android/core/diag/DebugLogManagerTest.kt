package com.rabbitcontrol.android.core.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipFile

class DebugLogManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun listNativeLogFilesFiltersOnlyLogAndRotatedBackup() {
        val filesDir = tempFolder.newFolder("files")
        val logsDir = DebugLogManager.logsDir(filesDir).apply { mkdirs() }
        File(logsDir, "debug-client.log").writeText("client line\n")
        File(logsDir, "debug-client.log.1").writeText("client old\n")
        File(logsDir, "debug-host.log").writeText("host line\n")
        File(logsDir, "auth.json").writeText("secret")
        File(logsDir, "notes.txt").writeText("ignore")
        File(logsDir, "subdir").mkdirs()

        val found = DebugLogManager.listNativeLogFiles(logsDir).map { it.name }
        assertEquals(listOf("debug-client.log", "debug-client.log.1", "debug-host.log"), found)

        val summary = DebugLogManager.inspectSummary(filesDir)
        assertEquals(logsDir.absolutePath, summary.logDirPath)
        assertEquals(3, summary.fileCount)
        assertEquals(found, summary.fileNames)
        assertEquals(
            "client line\n".length + "client old\n".length + "host line\n".length.toLong(),
            summary.totalBytes,
        )
    }

    @Test
    fun clearLogsDeletesLogAndZipFilesWithoutTouchingSecrets() {
        val filesDir = tempFolder.newFolder("files_clear")
        val cacheDir = tempFolder.newFolder("cache_clear")
        val logsDir = DebugLogManager.logsDir(filesDir).apply { mkdirs() }
        val exportDir = DebugLogManager.exportCacheDir(cacheDir).apply { mkdirs() }

        val clientLog = File(logsDir, "debug-client.log").apply { writeText("log") }
        val hostLog = File(logsDir, "debug-host.log.1").apply { writeText("log1") }
        val authFile = File(filesDir, "auth.json").apply { writeText("keep") }
        val staleZip = File(exportDir, "rabbitcontrol-android-logs-old.zip").apply { writeText("zip") }

        val deleted = DebugLogManager.clearLogs(filesDir, cacheDir)
        assertEquals(3, deleted)
        assertFalse(clientLog.exists())
        assertFalse(hostLog.exists())
        assertFalse(staleZip.exists())
        assertTrue(authFile.exists())
        assertEquals(0, DebugLogManager.inspectSummary(filesDir).fileCount)
    }

    @Test
    fun buildDiagnosticZipPackagesLogsDeviceInfoAndLogcat() {
        val filesDir = tempFolder.newFolder("files_zip")
        val cacheDir = tempFolder.newFolder("cache_zip")
        val logsDir = DebugLogManager.logsDir(filesDir).apply { mkdirs() }
        val clientLog = File(logsDir, "debug-client.log").apply { writeText("2026-12-03 [P2P CLIENT] ok\n") }

        val targetZip = File(DebugLogManager.exportCacheDir(cacheDir), "diag.zip")
        DebugLogManager.buildDiagnosticZip(
            targetZip = targetZip,
            nativeLogFiles = listOf(clientLog),
            deviceInfoText = "app_version: 0.2.8\n",
            logcatText = "12-03 I/RC_DIAG: test\n",
        )

        assertTrue(targetZip.isFile)
        ZipFile(targetZip).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toSet()
            assertEquals(setOf("device-info.txt", "logs/debug-client.log", "android-logcat.txt"), names)
            assertEquals("app_version: 0.2.8\n", zip.getInputStream(zip.getEntry("device-info.txt")).reader().readText())
            assertEquals("2026-12-03 [P2P CLIENT] ok\n", zip.getInputStream(zip.getEntry("logs/debug-client.log")).reader().readText())
            assertEquals("12-03 I/RC_DIAG: test\n", zip.getInputStream(zip.getEntry("android-logcat.txt")).reader().readText())
        }
    }

    @Test
    fun buildDiagnosticZipWorksWithZeroNativeLogs() {
        val cacheDir = tempFolder.newFolder("cache_empty_zip")
        val targetZip = File(DebugLogManager.exportCacheDir(cacheDir), "empty.zip")
        DebugLogManager.buildDiagnosticZip(
            targetZip = targetZip,
            nativeLogFiles = emptyList(),
            deviceInfoText = "debug_log_pref_enabled: false\n",
            logcatText = null,
        )

        ZipFile(targetZip).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("device-info.txt"), names)
        }
    }

    @Test
    fun formatLogSizeFormatsUnits() {
        assertEquals("0 B", DebugLogManager.formatLogSize(0))
        assertEquals("512 B", DebugLogManager.formatLogSize(512))
        assertEquals("1.5 KB", DebugLogManager.formatLogSize(1536))
        assertEquals("2.00 MB", DebugLogManager.formatLogSize(2L * 1024L * 1024L))
    }
}
