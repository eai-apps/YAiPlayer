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
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
 * into the background colour, and that tiny picture is stretched over the screen. One opaque image a time, so a weak
 * box draws nothing extra between the samples; when reading is slow, it is read less often.
 */
@Composable
fun VizoFog(source: FogSource, base: Color, active: Boolean, modifier: Modifier = Modifier) {
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(source, base, active) {
        if (!active) { frame = null; return@LaunchedEffect }
        val grab = Bitmap.createBitmap(FOG_W, FOG_H, Bitmap.Config.ARGB_8888)
        val ring = List(3) { Bitmap.createBitmap(FOG_W, FOG_H, Bitmap.Config.ARGB_8888) }
        val mist = FogMist(base)
        var shown = 0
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
            if (read) {
                val out = ring[shown % ring.size]
                if (withContext(Dispatchers.Default) { mist.mix(grab, out) }) { shown++; frame = out.asImageBitmap() }
            }
            delay(if (read) (costMs * 18).toLong().coerceIn(170, 1_200) else 300)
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

/** Softens a small picture, follows the previous ones slowly and keeps it dim enough to read text over. */
internal class FogMist(base: Color) {
    private val back = floatArrayOf(base.red * 255f, base.green * 255f, base.blue * 255f)
    private val light = back[0] * 0.3f + back[1] * 0.59f + back[2] * 0.11f > 128f
    private val pixels = IntArray(FOG_W * FOG_H)
    private val now = Array(3) { FloatArray(FOG_W * FOG_H) }
    private val swap = FloatArray(FOG_W * FOG_H)
    private val slow = Array(3) { FloatArray(FOG_W * FOG_H) }
    private var started = false

    /** False when [from] holds no picture yet. */
    fun mix(from: Bitmap, to: Bitmap): Boolean {
        from.getPixels(pixels, 0, FOG_W, 0, 0, FOG_W, FOG_H)
        if (pixels.all { it ushr 24 == 0 }) return false
        for (i in pixels.indices) {
            val p = pixels[i]
            now[0][i] = (p shr 16 and 255).toFloat(); now[1][i] = (p shr 8 and 255).toFloat(); now[2][i] = (p and 255).toFloat()
        }
        for (c in 0..2) {
            repeat(3) { blur(now[c], swap, FOG_W, FOG_H, 1, FOG_W); blur(swap, now[c], FOG_H, FOG_W, FOG_W, 1) }
            val s = slow[c]
            for (i in s.indices) s[i] = if (started) s[i] + (now[c][i] - s[i]) * 0.45f else now[c][i]
        }
        started = true
        for (i in pixels.indices) {
            val r = slow[0][i]; val g = slow[1][i]; val b = slow[2][i]
            val bright = (r * 0.3f + g * 0.59f + b * 0.11f) / 255f
            // The brighter the picture, the less of it comes through: white text must stay readable over snow.
            val k = if (light) 0.26f else 0.46f - 0.22f * bright
            fun part(v: Float, c: Int) = (back[c] + (v - back[c]) * k).roundToInt().coerceIn(0, 255)
            pixels[i] = (255 shl 24) or (part(r, 0) shl 16) or (part(g, 1) shl 8) or part(b, 2)
        }
        to.setPixels(pixels, 0, FOG_W, 0, 0, FOG_W, FOG_H)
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
