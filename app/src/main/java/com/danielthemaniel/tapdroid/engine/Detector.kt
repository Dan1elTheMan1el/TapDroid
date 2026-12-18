package com.danielthemaniel.tapdroid.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.danielthemaniel.tapdroid.model.Area
import com.danielthemaniel.tapdroid.model.Box
import com.danielthemaniel.tapdroid.model.Condition
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.Pt
import com.danielthemaniel.tapdroid.model.SearchMode
import kotlinx.coroutines.tasks.await
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.roundToInt

data class MatchResult(val point: Pt, val score: Double = 1.0, val text: String? = null)

object Detector {
    /** Details of the last search (best score/location, what OCR read), for the action log. */
    @Volatile var lastDebug: String = ""
    private var cvReady = false
    private val templates = HashMap<String, Mat>()
    private val recognizer by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }

    @Synchronized
    private fun ensureCv() {
        if (!cvReady) {
            cvReady = OpenCVLoader.initLocal()
            if (!cvReady) throw IllegalStateException("OpenCV failed to load")
        }
    }

    /** Region of the screen to search, in screen pixels. */
    fun searchRect(c: Condition, a: Box?, sw: Int, sh: Int, minW: Int = 1, minH: Int = 1): Rect {
        if (a == null || c.searchMode == SearchMode.FULL) return Rect(0, 0, sw, sh)
        val r = when (c.searchMode) {
            SearchMode.AREA -> Rect(a.x - 8, a.y - 8, a.x + a.w + 8, a.y + a.h + 8)
            else -> {
                val f = 1f + c.expandPct / 100f
                val cx = a.x + a.w / 2f
                val cy = a.y + a.h / 2f
                val hw = a.w * f / 2f
                val hh = a.h * f / 2f
                Rect((cx - hw).toInt(), (cy - hh).toInt(), (cx + hw).toInt(), (cy + hh).toInt())
            }
        }
        // Must be at least as big as the template.
        if (r.width() < minW) { val d = (minW - r.width() + 1) / 2; r.left -= d; r.right += d }
        if (r.height() < minH) { val d = (minH - r.height() + 1) / 2; r.top -= d; r.bottom += d }
        if (!r.intersect(0, 0, sw, sh)) r.set(0, 0, sw, sh)
        return r
    }

    suspend fun check(c: Condition, box: Box?, shot: Bitmap, scale: Float, group: Int = 0): MatchResult? = when (c) {
        is Condition.Image -> matchImage(c, box, shot, scale)
        is Condition.Text -> matchText(c, box, shot, group)
        is Condition.Expr -> null
    }

    private fun loadTemplate(file: String): Mat {
        templates[file]?.let { return it }
        val bmp = BitmapFactory.decodeFile(MacroStore.imageFile(file).absolutePath)
            ?: throw IllegalStateException("Template image missing: $file")
        val rgba = Mat()
        Utils.bitmapToMat(bmp, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        templates[file] = gray
        return gray
    }

    @Synchronized
    fun matchImage(c: Condition.Image, box: Box?, shot: Bitmap, scale: Float): MatchResult? {
        val file = c.imageFile ?: throw IllegalStateException("Image step has no captured image")
        ensureCv()
        val tmpl = loadTemplate(file)
        val r = searchRect(c, box, shot.width, shot.height, tmpl.cols(), tmpl.rows())
        if (r.width() < tmpl.cols() || r.height() < tmpl.rows()) return null

        val region = Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
        val rgba = Mat()
        Utils.bitmapToMat(region, rgba)
        val gray = Mat()
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        rgba.release()
        if (region !== shot) region.recycle()

        val s = scale.coerceIn(0.2f, 1f).toDouble()
        val src: Mat
        val t: Mat
        if (s < 0.999 && tmpl.cols() * s >= 8 && tmpl.rows() * s >= 8) {
            src = Mat(); t = Mat()
            Imgproc.resize(gray, src, Size(gray.cols() * s, gray.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
            Imgproc.resize(tmpl, t, Size(tmpl.cols() * s, tmpl.rows() * s), 0.0, 0.0, Imgproc.INTER_AREA)
            gray.release()
        } else {
            src = gray; t = tmpl
        }
        val usedScale = if (t === tmpl) 1.0 else s
        val result = Mat()
        try {
            if (src.cols() < t.cols() || src.rows() < t.rows()) return null
            Imgproc.matchTemplate(src, t, result, Imgproc.TM_CCOEFF_NORMED)
            val mm = Core.minMaxLoc(result)
            val score = mm.maxVal
            val x = r.left + (mm.maxLoc.x / usedScale).roundToInt() + tmpl.cols() / 2
            val y = r.top + (mm.maxLoc.y / usedScale).roundToInt() + tmpl.rows() / 2
            lastDebug = "best %.3f at (%d, %d), need %.2f, searched (%d, %d)-(%d, %d) of %dx%d".format(
                if (score.isNaN()) 0.0 else score, x, y, c.threshold, r.left, r.top, r.right, r.bottom, shot.width, shot.height,
            )
            if (score.isNaN() || score < c.threshold) return null
            return MatchResult(Pt(x, y), score)
        } finally {
            result.release()
            src.release()
            if (t !== tmpl) t.release()
        }
    }

    /** Recognizes text in [area] (or the whole shot). Returns the text and line boxes in screen coordinates. */
    suspend fun readText(shot: Bitmap, area: Box?): Pair<String, List<Pair<String, Rect>>> {
        val r = if (area == null) Rect(0, 0, shot.width, shot.height)
        else Rect(area.x, area.y, area.x + area.w, area.y + area.h).also { if (!it.intersect(0, 0, shot.width, shot.height)) it.set(0, 0, shot.width, shot.height) }
        val region = if (r.width() == shot.width && r.height() == shot.height) shot
        else Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
        val text = recognizer.process(InputImage.fromBitmap(region, 0)).await()
        val lines = text.textBlocks.flatMap { b -> b.lines }.map { l ->
            val bb = l.boundingBox ?: Rect(0, 0, r.width(), r.height())
            l.text to Rect(bb).apply { offset(r.left, r.top) }
        }
        return text.text to lines
    }

    suspend fun matchText(c: Condition.Text, box: Box?, shot: Bitmap, group: Int): MatchResult? {
        if (c.pattern.isEmpty() && !c.saveAllText) return null
        val r = searchRect(c, box, shot.width, shot.height)
        val region = if (r.width() == shot.width && r.height() == shot.height) shot
        else Bitmap.createBitmap(shot, r.left, r.top, r.width(), r.height())
        val text = recognizer.process(InputImage.fromBitmap(region, 0)).await()
        val opts = if (c.ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val rx = if (c.regex) Regex(c.pattern, opts) else Regex(Regex.escape(c.pattern), opts)

        fun center(b: Rect?): Pt = if (b == null) Pt(r.centerX(), r.centerY())
        else Pt(r.left + b.centerX(), r.top + b.centerY())

        fun out(m: kotlin.text.MatchResult, b: Rect?): MatchResult {
            val t = if (c.saveAllText) text.text else m.groupValues.getOrNull(group) ?: m.value
            return MatchResult(center(b), text = t)
        }

        for (block in text.textBlocks) for (line in block.lines) {
            // Prefer a single word/element when the pattern fits in one.
            for (el in line.elements) {
                val m = rx.find(el.text)
                if (m != null) return out(m, el.boundingBox)
            }
            val m = rx.find(line.text)
            if (m != null) return out(m, line.boundingBox)
        }
        for (block in text.textBlocks) {
            val m = rx.find(block.text)
            if (m != null) return out(m, block.boundingBox)
        }
        val all = rx.find(text.text)
        if (all != null) return out(all, null)
        lastDebug = "OCR read ${text.textBlocks.sumOf { it.lines.size }} lines in (${r.left}, ${r.top})-(${r.right}, ${r.bottom}): " +
            text.text.replace("\n", " | ").take(160)
        return null
    }

    fun forgetTemplate(file: String) {
        synchronized(this) { templates.remove(file)?.release() }
    }
}
