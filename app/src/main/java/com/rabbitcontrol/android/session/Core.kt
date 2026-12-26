package com.rabbitcontrol.android.session

import android.view.Surface
import com.rabbitcontrol.android.core.nativebridge.NativeLibraryLoader

/**
 * Low-level JNI bridge into `librabbitcontrol_android.so`.
 * Method names and package path match Rust `#[no_mangle]` symbols strictly.
 */
internal object Core {
    init {
        NativeLibraryLoader.ensureLoaded()
    }

    external fun setDebugLogEnabled(enabled: Boolean)
    external fun isDebugLogEnabled(): Boolean
    external fun debugLogDir(): String
    external fun setDebugLogDir(dir: String?): Boolean

    external fun coreInfo(): String
    external fun codecChoiceSnapshotJson(): String
    external fun peerSupportsPasswordVerify(): Boolean
    external fun resolveUiError(code: String, detail: String? = null): String
    external fun setProxyConfig(configJson: String): String
    external fun requestWol(deviceId: String): String
    external fun getUpnpStatus(): String
    external fun setUpnpEnabled(enabled: Boolean): String
    external fun setDeviceHardwareInfo(cpuModel: String?, memoryMb: Long, osVersion: String, gpuModel: String?)

    external fun initRuntime(
        filesDir: String,
        deviceName: String,
        deviceKey: String,
        codecsJson: String,
    ): String
    external fun account(requestJson: String): String
    external fun deviceId(raw: String): String?

    /** Normalized unsigned x/y, packed in the top/bottom 16 bits. */
    external fun pointer(x: Float, y: Float, width: Int, height: Int): Int

    /** The local input monitor inspects the same event bytes as rc-input. */
    external fun encodeInput(kind: Int, a: Int, b: Int): ByteArray

    external fun attachSurface(surface: Surface)
    external fun detachSurface()

    external fun pollSignalEvents(): String?
    external fun onNetworkChanged()
    external fun openSession(requestJson: String): String
    external fun disconnectSession(lockRemote: Boolean)
    external fun setPreferHardwareDecode(preferHardware: Boolean)
    external fun sendSessionCommand(commandJson: String)
    external fun pollSessionUpdates(includeMedia: Boolean): String?

    external fun sendMouseMove(x: Int, y: Int)
    external fun sendMouseButton(button: Int, pressed: Boolean)
    external fun sendMouseWheel(delta: Int, horizontal: Boolean)
    external fun sendKey(scancode: Int, pressed: Boolean, modifiers: Int)

    /** Window-mode input for remote app window [windowId]; [kind]: 1 move(x,y) 2 button(btn,pressed) 3 wheel(delta,horizontal) 4 key(scancode,pressed,mods). */
    external fun sendWindowInput(windowId: Int, kind: Int, a: Int, b: Int, c: Int)
    external fun attachWindowSurface(streamId: Int, surface: Surface?)
    external fun startWindowFileDrop(windowId: Int, x: Int, y: Int, path: String, fileName: String?): String

    external fun pushClipboardLocal(text: String)
    external fun pushImeSilent(text: String)
    external fun toolCall(requestJson: String): String
    external fun terminalGetCachedFont(fontId: String): ByteArray

    external fun setHostScreenMetrics(width: Int, height: Int)
    external fun setNativeHostEncoderEnabled(enabled: Boolean): Boolean
    external fun acquireHostInputSurface(expectedGeneration: Long): Surface?
    external fun hostEncoderDiagnostics(): String

    external fun startHost(configJson: String): String
    external fun stopHost()
    external fun hostCommand(commandJson: String): String
    external fun pollHostEvents(): String?
    external fun pushHostEncodedFrame(data: ByteArray, isKeyframe: Boolean)
    external fun pushHostEncodedFrameWithTimestamp(data: ByteArray, isKeyframe: Boolean, timestampDeltaUs: Long)
    external fun setHostWallpaperJpeg(data: ByteArray?): Boolean
    external fun setNetworkInterfacesJson(interfacesJson: String): Boolean
    external fun clearNetworkInterfaces()
    external fun upsertExternalLanPeer(peerJson: String): Boolean
    external fun removeExternalLanPeer(instanceId: Long)
    external fun lanPeersJson(): String
    external fun lookupLanAddrsJson(deviceId: String): String
}
