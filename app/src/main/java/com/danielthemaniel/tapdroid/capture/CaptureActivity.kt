package com.danielthemaniel.tapdroid.capture

import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.danielthemaniel.tapdroid.engine.ScreenGrabber
import com.danielthemaniel.tapdroid.model.Area
import com.danielthemaniel.tapdroid.model.Box
import com.danielthemaniel.tapdroid.model.MacroStore
import com.danielthemaniel.tapdroid.model.Pt
import com.danielthemaniel.tapdroid.model.Settings
import com.danielthemaniel.tapdroid.model.newId
import com.danielthemaniel.tapdroid.ui.MainActivity
import com.danielthemaniel.tapdroid.ui.TapDroidTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Launched from the capture notification. Starts invisible, screenshots whatever app is
 * underneath, then shows the screenshot so the user can pick a point or area.
 */
class CaptureActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val req = CaptureBus.pending.value
        if (req == null) {
            Toast.makeText(this, "Nothing to capture", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        CaptureBus.cancelNotification(this)
        lifecycleScope.launch {
            if (!req.virtual) delay(Settings.value.captureDelayMs.toLong())
            val bmp = try {
                if (req.virtual) withContext(Dispatchers.Default) { com.danielthemaniel.tapdroid.vdisplay.VirtualScreen.capture() }
                else ScreenGrabber.capture()
            } catch (t: Throwable) {
                Toast.makeText(this@CaptureActivity, "Capture failed: ${t.message}", Toast.LENGTH_LONG).show()
                CaptureBus.deliver(CaptureBus.Result.Cancelled)
                returnToApp(); return@launch
            }
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
            setContent {
                TapDroidTheme {
                    PickScreen(bmp, req.kind) { result ->
                        lifecycleScope.launch {
                            val final = when (result) {
                                is PickOut.Point -> CaptureBus.Result.Point(result.pt)
                                is PickOut.AreaOut -> {
                                    val file = if (req.saveImage) withContext(Dispatchers.IO) { saveCrop(bmp, result.area) } else null
                                    CaptureBus.Result.AreaPick(Area.of(result.area), file)
                                }
                                null -> CaptureBus.Result.Cancelled
                            }
                            CaptureBus.deliver(final)
                            returnToApp()
                        }
                    }
                }
            }
        }
    }

    private fun saveCrop(bmp: Bitmap, a: Box): String {
        val crop = Bitmap.createBitmap(bmp, a.x, a.y, a.w, a.h)
        val name = "img_${newId()}.png"
        FileOutputStream(File(MacroStore.imageDir, name)).use { crop.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return name
    }

    private fun returnToApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
}

sealed class PickOut {
    data class Point(val pt: Pt) : PickOut()
    data class AreaOut(val area: Box) : PickOut()
}

@Composable
private fun PickScreen(bmp: Bitmap, kind: CaptureBus.Kind, onDone: (PickOut?) -> Unit) {
    val image = remember { bmp.asImageBitmap() }
    val bw = bmp.width.toFloat()
    val bh = bmp.height.toFloat()
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var selA by remember { mutableStateOf<Offset?>(null) }   // bitmap coords
    var selB by remember { mutableStateOf<Offset?>(null) }
    var boxSize by remember { mutableStateOf(IntSize(1, 1)) }

    fun fit() = min(boxSize.width / bw, boxSize.height / bh)
    fun origin(): Offset {
        val f = fit()
        return Offset((boxSize.width - bw * f) / 2f, (boxSize.height - bh * f) / 2f) + pan
    }
    fun toImg(s: Offset): Offset {
        val t = fit() * zoom
        val o = origin()
        return Offset(((s.x - o.x) / t).coerceIn(0f, bw - 1), ((s.y - o.y) / t).coerceIn(0f, bh - 1))
    }
    fun toScreen(p: Offset): Offset {
        val t = fit() * zoom
        return origin() + p * t
    }

    BackHandler { onDone(null) }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    boxSize = size
                    val prevA = selA
                    val prevB = selB
                    var multi = false
                    val start = toImg(down.position)
                    selA = start; selB = start
                    while (true) {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            if (!multi) { multi = true; selA = prevA; selB = prevB }
                            val c = ev.calculateCentroid()
                            val z = ev.calculateZoom()
                            val p = ev.calculatePan()
                            val oldT = fit() * zoom
                            zoom = (zoom * z).coerceIn(1f, 12f)
                            val newT = fit() * zoom
                            // keep the point under the fingers in place
                            val f = fit()
                            val base = Offset((boxSize.width - bw * f) / 2f, (boxSize.height - bh * f) / 2f)
                            val raw = (c - base - pan) / oldT
                            pan = c - base - raw * newT + p
                        } else if (!multi && pressed.size == 1) {
                            selB = toImg(pressed[0].position)
                        }
                        ev.changes.forEach { it.consume() }
                        if (pressed.isEmpty()) break
                    }
                }
            }
        ) {
            boxSize = IntSize(size.width.toInt(), size.height.toInt())
            val t = fit() * zoom
            val o = origin()
            drawImage(
                image,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(bmp.width, bmp.height),
                dstOffset = IntOffset(o.x.roundToInt(), o.y.roundToInt()),
                dstSize = IntSize((bw * t).roundToInt(), (bh * t).roundToInt()),
            )
            val a = selA
            val b = selB
            if (a != null && b != null) {
                if (kind == CaptureBus.Kind.POINT) {
                    val s = toScreen(b)
                    drawLine(Color(0xFF4FC3F7), Offset(s.x, 0f), Offset(s.x, size.height), 2f)
                    drawLine(Color(0xFF4FC3F7), Offset(0f, s.y), Offset(size.width, s.y), 2f)
                    drawCircle(Color(0xFFFF5252), 10f, s, style = Stroke(3f))
                } else {
                    val sa = toScreen(a)
                    val sb = toScreen(b)
                    val r = Rect(min(sa.x, sb.x), min(sa.y, sb.y), max(sa.x, sb.x), max(sa.y, sb.y))
                    drawRect(Color(0x334FC3F7), r.topLeft, Size(r.width, r.height))
                    drawRect(Color(0xFF4FC3F7), r.topLeft, Size(r.width, r.height), style = Stroke(3f))
                }
            }
        }

        val a = selA
        val b = selB
        val areaOut: Box? = if (kind == CaptureBus.Kind.AREA && a != null && b != null) {
            val x = min(a.x, b.x).roundToInt()
            val y = min(a.y, b.y).roundToInt()
            val w = abs(a.x - b.x).roundToInt()
            val h = abs(a.y - b.y).roundToInt()
            if (w >= 8 && h >= 8) Box(x, y, min(w, bmp.width - x), min(h, bmp.height - y)) else null
        } else null
        val ptOut: Pt? = if (kind == CaptureBus.Kind.POINT && b != null) Pt(b.x.roundToInt(), b.y.roundToInt()) else null

        Column(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(12.dp)
            .background(Color(0xCC000000)).padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(
                when (kind) {
                    CaptureBus.Kind.POINT -> ptOut?.let { "Point (${it.x}, ${it.y})" } ?: "Touch to place a point. Pinch to zoom."
                    else -> areaOut?.let { "(${it.x}, ${it.y}) ${it.w} x ${it.h}" } ?: "Drag to select an area. Pinch to zoom."
                },
                color = Color.White,
            )
        }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().safeDrawingPadding().padding(16.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            OutlinedButton(onClick = { onDone(null) }) { Text("Cancel") }
            Spacer(Modifier.width(12.dp))
            OutlinedButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Text("Reset zoom") }
            Spacer(Modifier.width(12.dp))
            Button(
                enabled = areaOut != null || ptOut != null,
                onClick = {
                    if (ptOut != null) onDone(PickOut.Point(ptOut))
                    else if (areaOut != null) onDone(PickOut.AreaOut(areaOut))
                },
            ) { Text("Use this") }
        }
    }
}
