package com.danielthemaniel.tapdroid.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import com.danielthemaniel.tapdroid.shell.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Full-resolution screenshot through `screencap` (raw RGBA) in the Shizuku shell. */
object ScreenGrabber {
    suspend fun capture(): Bitmap = withContext(Dispatchers.IO) {
        val svc = Shell.require()
        val pfd = svc.screencap()
        val bytes = ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        decode(bytes)
    }

    fun decode(bytes: ByteArray): Bitmap {
        require(bytes.size > 16) { "screencap returned no data" }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val w = bb.getInt(0)
        val h = bb.getInt(4)
        val format = bb.getInt(8)
        val bpp = when (format) {
            1, 2 -> 4 // RGBA_8888 / RGBX_8888
            else -> throw IllegalStateException("Unsupported screencap pixel format $format")
        }
        val pixels = w * h * bpp
        val header = bytes.size - pixels
        require(header in 12..32) { "Unexpected screencap size (${bytes.size} for ${w}x$h)" }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(bytes, header, pixels))
        if (format == 2) bmp.setHasAlpha(false)
        return bmp
    }
}
