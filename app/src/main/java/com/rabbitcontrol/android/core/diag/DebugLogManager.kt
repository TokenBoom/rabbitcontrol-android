package com.rabbitcontrol.android.core.diag

import android.app.Activity
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.system.Os
import androidx.core.content.FileProvider
import com.rabbitcontrol.android.core.nativebridge.NativeLibraryLoader
import com.rabbitcontrol.android.core.nativebridge.MediaDiagnosticsModel
import com.rabbitcontrol.android.session.Core
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class DebugLogSummary(
    val logDirPath: String,
    val fileCount: Int,
    val totalBytes: Long,
    val fileNames: List<String>,
)

/**
 * Manages RabbitControl native debug logging (`RC_DEBUG_LOG`) and diagnostic log packaging/sharing.
 */
object DebugLogManager {
    const val PREFS_NAME = "rabbitcontrol_interaction_prefs"
    const val PREF_KEY_DEBUG_LOG = "debug_log_enabled"
    const val ENV_DEBUG_LOG = "RC_DEBUG_LOG"
    const val ENV_CONFIG_DIR = "RC_CONFIG_DIR"
    const val MAX_LOGCAT_BYTES = 2 * 1024 * 1024
    const val MAX_LOGCAT_LINES = 4000
    private const val ZIP_PREFIX = "rabbitcontrol-android-logs-"
    private const val ZIP_BUFFER_BYTES = 16 * 1024

    private val _nativeEnabled = MutableStateFlow(false)
    val nativeEnabled = _nativeEnabled.asStateFlow()

    @Volatile
    private var supportsHotToggle: Boolean? = null

    private fun savedEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(PREF_KEY_DEBUG_LOG, false)

    @Synchronized
    fun prepareNativeLogging(context: Context) {
        Os.setenv(ENV_CONFIG_DIR, context.filesDir.absolutePath, true)
        // Probe before initRuntime. Only legacy cores need the preference in the environment.
        supportsHotToggle = try {
            Core.isDebugLogEnabled()
            true
        } catch (_: UnsatisfiedLinkError) {
            val enabled = savedEnabled(context)
            Os.setenv(ENV_DEBUG_LOG, if (enabled) "1" else "0", true)
            _nativeEnabled.value = enabled
            false
        }
    }

    @Synchronized
    fun applySavedAfterInit(context: Context) {
        if (supportsHotToggle == true) applyToggle(savedEnabled(context))
    }

    @Synchronized
    fun applyToggle(enabled: Boolean) {
        if (supportsHotToggle == true) {
            try {
                Core.setDebugLogEnabled(enabled)
                _nativeEnabled.value = Core.isDebugLogEnabled()
                return
            } catch (_: UnsatisfiedLinkError) {
                supportsHotToggle = false
            }
        }
        if (supportsHotToggle == false) {
            Os.setenv(ENV_DEBUG_LOG, if (enabled) "1" else "0", true)
        }
    }

    internal fun logsDir(filesDir: File): File {
        val path = if (supportsHotToggle == true) runCatching { Core.debugLogDir() }.getOrNull() else null
        return if (path.isNullOrBlank()) File(filesDir, "logs") else File(path)
    }

    internal fun exportCacheDir(cacheDir: File): File = File(cacheDir, "debug_logs")

    internal fun listNativeLogFiles(logsDir: File): List<File> {
        if (!logsDir.isDirectory) return emptyList()
        return logsDir.listFiles()
            ?.asSequence()
            ?.filter { file ->
                file.isFile && (file.name.endsWith(".log") || file.name.endsWith(".log.1"))
            }
            ?.sortedBy { it.name }
            ?.toList()
            ?: emptyList()
    }

    fun inspectSummary(filesDir: File): DebugLogSummary {
        val dir = logsDir(filesDir)
        val files = listNativeLogFiles(dir)
        val total = files.sumOf { it.length().coerceAtLeast(0L) }
        return DebugLogSummary(
            logDirPath = dir.absolutePath,
            fileCount = files.size,
            totalBytes = total,
            fileNames = files.map { it.name },
        )
    }

    fun clearLogs(filesDir: File, cacheDir: File): Int {
        var deleted = 0
        for (file in listNativeLogFiles(logsDir(filesDir))) {
            if (file.delete()) deleted += 1
        }
        val exportDir = exportCacheDir(cacheDir)
        if (exportDir.isDirectory) {
            exportDir.listFiles()
                ?.filter { it.isFile && it.name.endsWith(".zip") }
                ?.forEach { file ->
                    if (file.delete()) deleted += 1
                }
        }
        return deleted
    }

    internal fun buildDiagnosticZip(
        targetZip: File,
        nativeLogFiles: List<File>,
        deviceInfoText: String,
        logcatText: String?,
    ): File {
        targetZip.parentFile?.mkdirs()
        ZipOutputStream(BufferedOutputStream(FileOutputStream(targetZip))).use { zos ->
            zos.putNextEntry(ZipEntry("device-info.txt"))
            zos.write(deviceInfoText.toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            val buffer = ByteArray(ZIP_BUFFER_BYTES)
            for (file in nativeLogFiles) {
                if (!file.isFile) continue
                zos.putNextEntry(ZipEntry("logs/${file.name}"))
                BufferedInputStream(FileInputStream(file), ZIP_BUFFER_BYTES).use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        zos.write(buffer, 0, read)
                    }
                }
                zos.closeEntry()
            }

            if (!logcatText.isNullOrBlank()) {
                zos.putNextEntry(ZipEntry("android-logcat.txt"))
                zos.write(logcatText.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return targetZip
    }

    internal fun formatLogSize(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            else -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        }
    }

    fun exportDiagnosticZip(context: Context, desiredEnabled: Boolean, media: MediaDiagnosticsModel?): File {
        val cacheDir = exportCacheDir(context.cacheDir)
        if (cacheDir.isDirectory) {
            cacheDir.listFiles()
                ?.filter { it.isFile && it.name.startsWith(ZIP_PREFIX) && it.name.endsWith(".zip") }
                ?.forEach { it.delete() }
        }
        val nativeFiles = listNativeLogFiles(logsDir(context.filesDir))
        val logcat = captureCurrentProcessLogcat()
        val deviceInfo = buildDeviceInfoReport(context, desiredEnabled, nativeFiles, media)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val zipFile = File(cacheDir, "$ZIP_PREFIX$stamp.zip")
        return buildDiagnosticZip(
            targetZip = zipFile,
            nativeLogFiles = nativeFiles,
            deviceInfoText = deviceInfo,
            logcatText = logcat,
        )
    }

    fun shareDiagnosticZip(context: Context, zipFile: File, chooserTitle: String) {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            zipFile,
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, zipFile.name)
            clipData = ClipData.newRawUri(zipFile.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(sendIntent, chooserTitle).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(chooser)
    }

    private fun buildDeviceInfoReport(
        context: Context,
        desiredEnabled: Boolean,
        nativeFiles: List<File>,
        media: MediaDiagnosticsModel?,
    ): String {
        val now = Date()
        val utcFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        val localFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US)

        @Suppress("DEPRECATION")
        val pkgInfo = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (pkgInfo != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo?.versionCode?.toLong() ?: -1L
        }
        val coreState = NativeLibraryLoader.state.value
        return buildString {
            appendLine("RabbitControl Android Diagnostic Report")
            appendLine("======================================")
            appendLine("timestamp_utc: ${utcFmt.format(now)}")
            appendLine("timestamp_local: ${localFmt.format(now)}")
            appendLine("package: ${context.packageName}")
            appendLine("app_version: $versionName ($versionCode)")
            appendLine("core_version: ${coreState.version}")
            appendLine("core_git_sha: ${coreState.coreGitSha}")
            appendLine("core_abi_version: ${coreState.abiVersion}")
            appendLine("core_source: ${if (coreState.isDynamic) "dynamic" else "bundled"} (built_in=${coreState.builtInVersion})")
            appendLine("android_release: ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
            appendLine("device: ${Build.MANUFACTURER} ${Build.MODEL} (brand=${Build.BRAND})")
            appendLine("supported_abis: ${Build.SUPPORTED_ABIS.joinToString(",")}")
            appendLine("pid: ${Process.myPid()}")
            appendLine("debug_log_pref_enabled: $desiredEnabled")
            appendLine("debug_log_process_native_active: ${nativeEnabled.value}")
            val hostEncoder = try {
                Core.hostEncoderDiagnostics()
            } catch (_: UnsatisfiedLinkError) {
                null
            }
            if (hostEncoder != null) appendLine("host_encoder_diagnostics: $hostEncoder")
            if (media != null) appendLine("media_diagnostics: $media")
            appendLine("native_logs_dir: ${logsDir(context.filesDir).absolutePath}")
            appendLine("native_log_files (${nativeFiles.size}):")
            if (nativeFiles.isEmpty()) {
                appendLine("  - (none)")
            } else {
                for (file in nativeFiles) {
                    appendLine("  - ${file.name} (${file.length()} bytes / ${formatLogSize(file.length())})")
                }
            }
        }
    }

    private fun captureCurrentProcessLogcat(): String? = runCatching {
        val pid = Process.myPid()
        val proc = ProcessBuilder("logcat", "-d", "-v", "threadtime", "--pid=$pid")
            .redirectErrorStream(true)
            .start()
        val lines = ArrayDeque<String>(512)
        var totalBytes = 0
        proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
            while (true) {
                val line = reader.readLine() ?: break
                lines.addLast(line)
                totalBytes += line.length + 1
                while (lines.size > MAX_LOGCAT_LINES || totalBytes > MAX_LOGCAT_BYTES) {
                    val dropped = lines.removeFirstOrNull() ?: break
                    totalBytes -= (dropped.length + 1)
                }
            }
        }
        proc.waitFor(3, TimeUnit.SECONDS)
        if (proc.isAlive) proc.destroyForcibly()
        if (lines.isEmpty()) null else lines.joinToString("\n")
    }.getOrNull()
}
