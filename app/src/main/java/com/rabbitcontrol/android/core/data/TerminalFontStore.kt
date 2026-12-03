package com.rabbitcontrol.android.core.data

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.SystemFonts
import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest

data class TerminalFontChoice(val id: String, val family: String, val monospace: Boolean)

internal class TerminalFontStore(private val filesDir: File) {
    private data class LocalFont(val file: File, val index: Int)

    private val local by lazy {
        SystemFonts.getAvailableFonts()
            .mapNotNull { font -> font.file?.let { LocalFont(it, font.ttcIndex) } }
            .distinct()
            .associateBy { "local:${it.file.path}#${it.index}" }
    }

    fun localChoices(): List<TerminalFontChoice> = local.mapNotNull { (id, font) ->
        val face = localTypeface(font) ?: return@mapNotNull null
        val paint = Paint().apply { typeface = face; textSize = 24f }
        if (!paint.hasGlyph("A") || !paint.hasGlyph("0")) return@mapNotNull null
        val narrow = paint.measureText("i")
        val monospace = listOf("W", "0", " ").all { kotlin.math.abs(paint.measureText(it) - narrow) < 0.1f }
        val name = font.file.nameWithoutExtension.replace('-', ' ').replace('_', ' ')
        val label = if (font.index == 0) name else "$name (${font.index + 1})"
        TerminalFontChoice(id, label, monospace)
    }.sortedWith(compareByDescending<TerminalFontChoice> { it.monospace }.thenBy { it.family.lowercase() })

    fun loadTypeface(id: String): Typeface = when {
        id.startsWith("local:") -> local[id]?.let(::localTypeface)
        id.startsWith("remote:") -> remoteFile(id)?.let { file ->
            runCatching { Typeface.Builder(file).build() }.getOrNull()
        }
        else -> null
    } ?: Typeface.MONOSPACE

    fun saveRemoteFont(bytes: ByteArray): String {
        require(bytes.size in 4..MAX_REMOTE_FONT_BYTES) { "Invalid remote font size" }
        val signature = bytes.take(4).toByteArray()
        require(
            signature.contentEquals(byteArrayOf(0, 1, 0, 0)) ||
                signature.contentEquals("OTTO".encodeToByteArray()) ||
                signature.contentEquals("ttcf".encodeToByteArray()),
        ) { "Unsupported Android font format" }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val id = "remote:$digest"
        val file = checkNotNull(remoteFile(id))
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            atomic.finishWrite(output)
        } catch (error: Exception) {
            atomic.failWrite(output)
            throw error
        }
        if (runCatching { Typeface.Builder(file).build() }.getOrNull() == null) {
            atomic.delete()
            error("Unable to load remote font")
        }
        return id
    }

    private fun remoteFile(id: String): File? {
        val digest = id.removePrefix("remote:")
        if (!digest.matches(Regex("[0-9a-f]{64}"))) return null
        return File(File(filesDir, "terminal-fonts"), "$digest.font")
    }

    private fun localTypeface(font: LocalFont): Typeface? =
        runCatching { Typeface.Builder(font.file).setTtcIndex(font.index).build() }.getOrNull()

    private companion object {
        const val MAX_REMOTE_FONT_BYTES = 20 * 1024 * 1024
    }
}
