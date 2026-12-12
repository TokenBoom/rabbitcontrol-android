package com.rabbitcontrol.android.core.nativebridge

import android.content.Context
import android.os.Build
import android.os.Environment
import android.system.Os
import android.util.Log
import com.rabbitcontrol.android.core.data.InteractionPrefsStore
import com.rabbitcontrol.android.core.diag.DebugLogManager
import com.rabbitcontrol.android.core.data.ProxyConfigStore
import com.rabbitcontrol.android.core.session.NetworkInterfaceSnapshotMonitor
import com.rabbitcontrol.android.core.session.NsdLanDiscovery
import com.rabbitcontrol.android.session.Core
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Ensures `librabbitcontrol_android.so` loading, MediaCodec capability probing,
 * and `Core.initRuntime` happen off the UI thread during cold start, while allowing
 * any early caller to await readiness safely without duplicate initialization.
 */
internal object NativeRuntimeBootstrap {
    private val started = AtomicBoolean(false)
    @Volatile
    private var ready = false
    private val latch = CountDownLatch(1)

    fun startAsync(context: Context) {
        val appCtx = context.applicationContext
        if (started.compareAndSet(false, true)) {
            thread(name = "rc-native-init", priority = Thread.NORM_PRIORITY + 1) {
                doInit(appCtx)
            }
        }
    }

    fun ensureReady(context: Context? = null) {
        if (ready) return
        if (context != null && started.compareAndSet(false, true)) {
            doInit(context.applicationContext)
            return
        }
        runCatching { latch.await() }
    }

    val isReady: Boolean
        get() = ready

    private fun doInit(appContext: Context) {
        try {
            NativeLibraryLoader.bindApplication(appContext)
            runCatching { configureHostFileTransferHome(appContext) }
                .onFailure { Log.w("RC_DIAG", "Could not configure host file transfer directory", it) }
            DebugLogManager.prepareNativeLogging(appContext)
            val rawInfo = runCatching { Core.coreInfo() }.getOrNull()
            val deviceName = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
            val deviceKey = DeviceKeyProvider.resolveStableDeviceKey(appContext).orEmpty()
            val codecsJson = HardwareCodecProbe.probeCodecCandidatesJson()
            runCatching { DeviceHardwareProbe.publish(appContext) }
            Core.initRuntime(appContext.filesDir.absolutePath, deviceName, deviceKey, codecsJson)
            // minSdk is 29. Older ABI v2 libraries still drive the Kotlin encoder.
            try {
                val enabled = Core.setNativeHostEncoderEnabled(true)
                Log.i("RC_DIAG", "Native host encoder enabled=$enabled")
            } catch (_: UnsatisfiedLinkError) {
                Log.i("RC_DIAG", "Using legacy host encoder")
            }
            DebugLogManager.applySavedAfterInit(appContext)
            runCatching { NetworkInterfaceSnapshotMonitor.pushSnapshotNow(appContext, force = true) }
            ProxyConfigStore(appContext).applySavedOnStartup()
            val upnpEnabled = InteractionPrefsStore(appContext).state.value.upnpEnabled
            runCatching { Core.setUpnpEnabled(upnpEnabled) }
            NativeLibraryLoader.onRuntimeVerified(rawInfo)
            NsdLanDiscovery.onRuntimeReady(appContext)
            Log.i("RC_DIAG", "initRuntime ok: stableKey=${deviceKey.isNotEmpty()} coreInfo=$rawInfo")
        } catch (err: Throwable) {
            NativeLibraryLoader.onRuntimeInitFailed(err)
            Log.e("RC_DIAG", "initRuntime FAILED", err)
        } finally {
            ready = true
            latch.countDown()
        }
    }

    private fun configureHostFileTransferHome(context: Context) {
        val externalDir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?.let { File(it, "FileTransfer") }
        val directory = externalDir?.takeIf { isWritableDirectory(it) }
            ?: File(context.filesDir, "host_file_transfer")
        check(isWritableDirectory(directory)) { "Cannot create the host file transfer directory" }

        // The native file service uses HOME for a directory request without a path
        // and for uploads without a destination. Android's default HOME is `/`.
        // Keep the transfer directory separate from native config (RC_CONFIG_DIR).
        Os.setenv("HOME", directory.absolutePath, true)
    }

    private fun isWritableDirectory(directory: File): Boolean =
        (directory.isDirectory || directory.mkdirs()) && directory.canWrite()
}
