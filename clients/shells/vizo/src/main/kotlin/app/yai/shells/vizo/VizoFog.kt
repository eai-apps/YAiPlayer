/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import java.lang.ref.WeakReference
import kotlin.coroutines.resume
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/** The view the playing channel is drawn on; the app's video surface puts itself here. */
class FogSource {
    private var ref = WeakReference<View>(null)
    var view: View?
        get() = ref.get()
        set(value) { ref = WeakReference(value) }
}

/** Set around a channel list that has the fog on; the video surface below it reports to it. */
val LocalFogSource = staticCompositionLocalOf<FogSource?> { null }

/**
 * Owner 24.12 (п.250): the playing channel behind a channel list, as if in fog. No second stream and no blur effect
 * (Android 10 has none): a few times a second the picture on screen is read at [FOG_W] x [FOG_H] px, softened and mixed
 * into the background colour, and that tiny picture is stretched over the screen; when reading is slow, it is read less
 * often. Between two readings the fog flows from one to the other in small steps (owner 25.12, п.295: it used to jump
 * from sample to sample) — a step is 2300 px of arithmetic off the main thread and one opaque image, and a box that
 * misses frames gets half as many steps.
 */
@Composable
fun VizoFog(source: FogSource, base: Color, active: Boolean, modifier: Modifier = Modifier) {
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source, base, active) {
        if (!active) { frame = null; return@LaunchedEffect }
        val grab = Bitmap.createBitmap(FOG_W, FOG_H, Bitmap.Config.ARGB_8888)
        val ring = List(3) { Bitmap.createBitmap(FOG_W, FOG_H, Bitmap.Config.ARGB_8888) }
        val mist = FogMist(base)
        var everyMs = 300L
        launch {
            var costMs = 0f
            while (true) {
                var read = false
                val view = source.view
                if (view != null && view.isAttachedToWindow && view.windowVisibility == View.VISIBLE && view.width > 0) {
                    if (view is TextureView && view.isAvailable) {
                        val from = System.nanoTime()
                        read = runCatching { view.getBitmap(grab) }.isSuccess
                        costMs = costMs * 0.7f + (System.nanoTime() - from) / 1_000_000f * 0.3f
                    } else if (view is SurfaceView && view.holder.surface?.isValid == true) read = view.copyTo(grab)
                }
                if (read) withContext(Dispatchers.Default) { mist.aim(grab) }
                everyMs = if (read) (costMs * 18).toLong().coerceIn(170, 1_200) else 300
                delay(everyMs)
            }
        }
        var shown = 0
        var last = 0L
        var lastFrame = 0L
        var frameMs = 16f
        while (true) {
            val now = withFrameNanos { it } / 1_000_000L
            if (lastFrame != 0L) frameMs += ((now - lastFrame).coerceAtMost(100) - frameMs) * 0.05f
            lastFrame = now
            val passed = now - last
            if (passed < if (frameMs > SLOW_FRAME_MS) 80 else 40) continue
            last = now
            // About as long as the way to the next reading: the fog arrives just as the next one is there.
            val part = 1f - exp(-passed.coerceAtMost(200) / (everyMs * 0.9f).coerceAtLeast(260f))
            val out = ring[shown % ring.size]
            if (withContext(Dispatchers.Default) { mist.step(part, out) }) { shown++; frame = out.asImageBitmap() }
            lastFrame = 0L
        }
    }
    Box(modifier.drawBehind { frame?.let { image ->
        // Fill the screen and cut the sides, as a picture does (a phone is upright).
        val scale = maxOf(size.width / image.width, size.height / image.height)
        val w = (size.width / scale).roundToInt().coerceIn(1, image.width)
        val h = (size.height / scale).roundToInt().coerceIn(1, image.height)
        drawImage(
            image, srcOffset = IntOffset((image.width - w) / 2, (image.height - h) / 2), srcSize = IntSize(w, h),
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low,
        )
    } })
}

private suspend fun SurfaceView.copyTo(target: Bitmap): Boolean = suspendCancellableCoroutine { result ->
    runCatching {
        PixelCopy.request(this, target, { if (result.isActive) result.resume(it == PixelCopy.SUCCESS) }, Handler(Looper.getMainLooper()))
    }.onFailure { if (result.isActive) result.resume(false) }
}

internal const val FOG_W = 64
internal const val FOG_H = 36

/** Frames slower than this on average: a weak box. */
private const val SLOW_FRAME_MS = 26f

/** Softens a small picture, follows the previous ones slowly and keeps it dim enough to read text over. */
internal class FogMist(base: Color) {
    private val back = floatArrayOf(base.red * 255f, base.green * 255f, base.blue * 255f)
    private val light = back[0] * 0.3f + back[1] * 0.59f + back[2] * 0.11f > 128f
    private val pixels = IntArray(FOG_W * FOG_H)
    private val out = IntArray(FOG_W * FOG_H)
    private val swap = FloatArray(FOG_W * FOG_H)
    private val slow = Array(3) { FloatArray(FOG_W * FOG_H) }
    /** The softened picture the fog is flowing to; replaced whole, so a step never sees half of it. */
    @Volatile private var target: Array<FloatArray>? = null
    private var started = false

    /** Takes a new picture as the goal. False when [from] holds none yet. */
    fun aim(from: Bitmap): Boolean {
        from.getPixels(pixels, 0, FOG_W, 0, 0, FOG_W, FOG_H)
        if (pixels.all { it ushr 24 == 0 }) return false
        val next = Array(3) { FloatArray(FOG_W * FOG_H) }
        for (i in pixels.indices) {
            val p = pixels[i]
            next[0][i] = (p shr 16 and 255).toFloat(); next[1][i] = (p shr 8 and 255).toFloat(); next[2][i] = (p and 255).toFloat()
        }
        for (c in 0..2) repeat(3) { blur(next[c], swap, FOG_W, FOG_H, 1, FOG_W); blur(swap, next[c], FOG_H, FOG_W, FOG_W, 1) }
        target = next
        return true
    }

    /** Moves [part] (0..1) of the way to the goal and draws it into [to]. False when nothing visible changed. */
    fun step(part: Float, to: Bitmap): Boolean {
        val goal = target ?: return false
        val first = !started
        started = true
        var moved = 0f
        for (c in 0..2) {
            val s = slow[c]; val g = goal[c]
            for (i in s.indices) {
                val d = if (first) g[i] - s[i] else (g[i] - s[i]) * part
                s[i] += d
                val far = if (d < 0f) -d else d
                if (far > moved) moved = far
            }
        }
        if (!first && moved < 0.25f) return false // a still picture costs no redraw
        for (i in out.indices) {
            val r = slow[0][i]; val g = slow[1][i]; val b = slow[2][i]
            val bright = (r * 0.3f + g * 0.59f + b * 0.11f) / 255f
            // The brighter the picture, the less of it comes through: white text must stay readable over snow.
            val k = if (light) 0.26f else 0.46f - 0.22f * bright
            fun tone(v: Float, c: Int) = (back[c] + (v - back[c]) * k).roundToInt().coerceIn(0, 255)
            out[i] = (255 shl 24) or (tone(r, 0) shl 16) or (tone(g, 1) shl 8) or tone(b, 2)
        }
        to.setPixels(out, 0, FOG_W, 0, 0, FOG_W, FOG_H)
        return true
    }

    /** One box pass of radius 2 along lines of [length] px ([step] apart), [lines] of them ([jump] apart). */
    private fun blur(from: FloatArray, to: FloatArray, length: Int, lines: Int, step: Int, jump: Int) {
        for (l in 0 until lines) for (x in 0 until length) {
            var sum = 0f
            for (d in -2..2) sum += from[l * jump + (x + d).coerceIn(0, length - 1) * step]
            to[l * jump + x * step] = sum / 5f
        }
    }
}
