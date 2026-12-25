/* Copyright (c) 2026 YAi. See LICENSE for the terms applicable to this copy. */
package app.yai.shells.vizo

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** The drawings on the radio's covers (owner 25.12, п.309–310): one per kind of music, drawn with a few strokes. */
enum class VizoRadioMotif { BARS, WAVES, VINYL, SUN, STRINGS, DISCO, STARS, KEYS, BOLT, RINGS, FILM, BALLOONS, SNOW, BALL, SPARKS, HEART, GLOBE, RECEIVER }

/** The light of a cover: its brightest colour, never too dark to glow. */
internal fun neonOf(colors: List<Color>): Color {
    val best = colors.maxBy { it.luminance() }
    return lerp(best, Color.White, if (best.luminance() < 0.12f) 0.55f else if (best.luminance() < 0.35f) 0.35f else 0.12f)
}

private const val TURN = (2 * PI).toFloat()

/** Draws [motif] in the right part of the cover. [phase] runs 0..1 in a loop while the cover moves; 0 stands still. */
internal fun DrawScope.radioMotif(motif: VizoRadioMotif, color: Color, phase: Float) {
    val w = size.width
    val h = size.height
    val thin = Stroke(h * 0.016f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val bold = Stroke(h * 0.034f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val centre = Offset(w * 0.72f, h * 0.42f)
    val r = minOf(h * 0.34f, w * 0.30f)
    fun at(angle: Float, radius: Float, from: Offset = centre) = Offset(from.x + cos(angle) * radius, from.y + sin(angle) * radius)
    when (motif) {
        VizoRadioMotif.BARS -> {
            val n = 13
            val step = w / n
            for (i in 0 until n) {
                val tall = h * (0.16f + 0.40f * abs(sin(i * 1.27f + 0.6f + phase * TURN / 2f)))
                drawRoundRect(
                    color.copy(alpha = 0.20f + 0.45f * i / n), Offset(i * step + step * 0.2f, h * 0.74f - tall),
                    Size(step * 0.6f, tall), CornerRadius(step * 0.3f),
                )
            }
        }
        VizoRadioMotif.WAVES -> for (k in 0 until 5) {
            val path = Path()
            for (i in 0..36) {
                val x = w * i / 36f
                val y = h * (0.20f + k * 0.11f) + sin(i * 0.30f + k * 0.8f + phase * TURN) * h * 0.075f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color.copy(alpha = 0.62f - k * 0.10f), style = if (k == 0) bold else thin)
        }
        VizoRadioMotif.VINYL -> {
            drawCircle(Color.Black.copy(alpha = 0.32f), r * 1.18f, centre)
            for (k in 0 until 5) drawCircle(color.copy(alpha = 0.20f + k * 0.05f), r * (1.14f - k * 0.17f), centre, style = thin)
            for (side in 0..1) drawArc(
                color.copy(alpha = 0.85f), phase * 360f + side * 180f - 60f, 46f, false,
                Offset(centre.x - r * 0.92f, centre.y - r * 0.92f), Size(r * 1.84f, r * 1.84f), style = bold,
            )
            drawCircle(color.copy(alpha = 0.9f), r * 0.24f, centre)
            drawCircle(Color.Black.copy(alpha = 0.55f), r * 0.07f, centre)
        }
        VizoRadioMotif.SUN -> {
            val sun = r * 1.1f
            for (k in 0 until 9) {
                val dy = -sun + sun * 2f * (k + 0.5f) / 9f
                val half = sqrt((sun * sun - dy * dy).coerceAtLeast(0f))
                val thick = sun * 2f / 9f * (1.02f - k * 0.075f)
                drawRect(color.copy(alpha = 0.88f - k * 0.06f), Offset(centre.x - half, centre.y + dy - thick / 2f), Size(half * 2f, thick))
            }
            for (k in 0 until 4) {
                val y = h * 0.66f + h * 0.055f * ((k + phase) % 4f)
                drawLine(color.copy(alpha = 0.30f), Offset(0f, y), Offset(w, y), thin.width)
            }
        }
        VizoRadioMotif.STRINGS -> {
            drawCircle(Color.Black.copy(alpha = 0.28f), r, centre)
            drawCircle(color.copy(alpha = 0.55f), r, centre, style = bold)
            for (k in 0 until 6) {
                val x = centre.x - r * 0.55f + r * 0.22f * k
                val bend = sin(phase * TURN * 2f + k) * r * 0.10f * if (phase == 0f) 0f else 1f
                val path = Path().apply { moveTo(x, 0f); quadraticTo(x + bend, centre.y, x, h * 0.86f) }
                drawPath(path, color.copy(alpha = 0.80f - k * 0.07f), style = Stroke(thin.width * (1.5f - k * 0.13f)))
            }
        }
        VizoRadioMotif.DISCO, VizoRadioMotif.GLOBE -> {
            val ball = r * 1.08f
            drawCircle(color.copy(alpha = 0.14f), ball, centre)
            drawCircle(color.copy(alpha = 0.75f), ball, centre, style = bold)
            for (k in -2..2) {
                val y = ball * k * 0.32f
                val half = sqrt(ball * ball - y * y)
                drawLine(color.copy(alpha = 0.42f), Offset(centre.x - half, centre.y + y), Offset(centre.x + half, centre.y + y), thin.width)
            }
            for (k in 0 until 4) {
                val half = ball * abs(cos((k + phase) / 4f * PI.toFloat()))
                drawOval(color.copy(alpha = 0.42f), Offset(centre.x - half, centre.y - ball), Size(half * 2f, ball * 2f), style = thin)
            }
            if (motif == VizoRadioMotif.DISCO) {
                drawLine(color.copy(alpha = 0.6f), Offset(centre.x, 0f), Offset(centre.x, centre.y - ball), thin.width)
                for (k in 0 until 4) spark(at(k * 1.7f + 0.4f, ball * 1.32f), ball * (0.12f + 0.10f * abs(sin(phase * TURN + k))), color)
            }
        }
        VizoRadioMotif.RECEIVER -> {
            // A radio set: the case, the speaker, the dial and the knobs, an aerial with its waves.
            // It fits whole into a wide line and into a narrow tile.
            val wide = minOf(h * 0.78f, w * 0.44f)
            val tall = wide * 0.55f
            val left = w * 0.94f - wide
            val top = h * 0.62f - tall * 0.55f
            val round = CornerRadius(tall * 0.2f)
            drawRoundRect(Color.Black.copy(alpha = 0.34f), Offset(left, top), Size(wide, tall), round)
            drawRoundRect(color, Offset(left, top), Size(wide, tall), round, style = bold)
            val speaker = Offset(left + tall * 0.52f, top + tall * 0.5f)
            for (k in 0 until 3) drawCircle(color.copy(alpha = 0.95f - k * 0.2f), tall * (0.34f - k * 0.11f) * (1f + 0.05f * sin(phase * TURN * 2f + k)), speaker, style = if (k == 0) bold else thin)
            val dial = left + tall * 1.06f
            val end = left + wide - tall * 0.18f
            drawLine(color.copy(alpha = 0.85f), Offset(dial, top + tall * 0.34f), Offset(end, top + tall * 0.34f), thin.width)
            for (k in 0..6) {
                val x = dial + (end - dial) * k / 6f
                drawLine(color.copy(alpha = 0.7f), Offset(x, top + tall * 0.34f), Offset(x, top + tall * (if (k % 3 == 0) 0.18f else 0.25f)), thin.width)
            }
            val needle = dial + (end - dial) * (0.62f + 0.16f * sin(phase * TURN))
            drawLine(Color.White, Offset(needle, top + tall * 0.14f), Offset(needle, top + tall * 0.42f), bold.width)
            drawCircle(color, tall * 0.10f, Offset(dial + (end - dial) * 0.28f, top + tall * 0.68f))
            drawCircle(color, tall * 0.10f, Offset(dial + (end - dial) * 0.74f, top + tall * 0.68f))
            val tip = Offset(left + wide * 0.86f, top - tall * 0.62f)
            drawLine(color, Offset(left + wide * 0.30f, top), tip, bold.width, StrokeCap.Round)
            for (k in 0 until 2) {
                val grow = ((k + phase * 2f) % 2f) / 2f
                val ring = tall * (0.16f + 0.26f * grow)
                drawArc(color.copy(alpha = 0.9f - 0.5f * grow), -75f, 110f, false, Offset(tip.x - ring, tip.y - ring), Size(ring * 2f, ring * 2f), style = thin)
            }
        }
        VizoRadioMotif.STARS -> {
            for (i in 0 until 26) {
                val x = ((i * 73 + 17) % 101) / 101f * w
                val y = ((i * 47 + 29) % 97) / 97f * h * 0.72f
                drawCircle(color.copy(alpha = 0.25f + 0.55f * abs(sin(i + phase * TURN / 2f))), h * (0.006f + (i % 3) * 0.004f), Offset(x, y))
            }
            val moon = Path().apply {
                val left = centre.x - r * 0.7f
                moveTo(centre.x + r * 0.05f, centre.y - r * 0.78f)
                cubicTo(left - r * 0.45f, centre.y - r * 0.6f, left - r * 0.45f, centre.y + r * 0.85f, centre.x + r * 0.35f, centre.y + r * 0.72f)
                cubicTo(centre.x - r * 0.35f, centre.y + r * 0.45f, centre.x - r * 0.45f, centre.y - r * 0.4f, centre.x + r * 0.05f, centre.y - r * 0.78f)
                close()
            }
            drawPath(moon, color.copy(alpha = 0.9f))
        }
        VizoRadioMotif.KEYS -> {
            val n = 9
            val key = w / n
            val lit = ((phase * 4f).toInt() * 2 + 5) % n
            for (i in 0 until n) drawRoundRect(
                color.copy(alpha = if (i == lit) 0.85f else 0.30f), Offset(i * key + key * 0.05f, h * 0.10f), Size(key * 0.9f, h * 0.54f), CornerRadius(key * 0.14f),
            )
            for (i in 0 until n - 1) if (i % 7 != 2 && i % 7 != 6) drawRoundRect(
                Color.Black.copy(alpha = 0.72f), Offset((i + 1) * key - key * 0.28f, h * 0.10f), Size(key * 0.56f, h * 0.33f), CornerRadius(key * 0.12f),
            )
        }
        VizoRadioMotif.BOLT -> {
            fun bolt(x: Float, y: Float, s: Float, alpha: Float) = drawPath(
                Path().apply {
                    moveTo(x + s * 0.20f, y - s); lineTo(x - s * 0.52f, y + s * 0.14f); lineTo(x - s * 0.04f, y + s * 0.14f)
                    lineTo(x - s * 0.20f, y + s); lineTo(x + s * 0.52f, y - s * 0.20f); lineTo(x + s * 0.05f, y - s * 0.20f); close()
                },
                color.copy(alpha = alpha),
            )
            bolt(centre.x, centre.y, r * 1.12f, 0.70f + 0.25f * abs(sin(phase * TURN)))
            bolt(w * 0.38f, h * 0.30f, r * 0.5f, 0.28f)
            bolt(w * 0.93f, h * 0.62f, r * 0.42f, 0.24f)
        }
        VizoRadioMotif.RINGS -> {
            drawCircle(color, r * 0.15f, centre)
            drawLine(color.copy(alpha = 0.8f), centre, Offset(centre.x, h * 0.80f), bold.width)
            for (k in 0 until 4) {
                val grow = ((k + phase) % 4f) / 4f
                val radius = r * (0.35f + grow * 1.05f)
                for (side in 0..1) drawArc(
                    color.copy(alpha = 0.80f * (1f - grow * 0.75f)), side * 180f - 42f, 84f, false,
                    Offset(centre.x - radius, centre.y - radius), Size(radius * 2f, radius * 2f), style = bold,
                )
            }
        }
        VizoRadioMotif.FILM -> {
            val y = h * 0.16f
            val tall = h * 0.46f
            drawRect(Color.Black.copy(alpha = 0.42f), Offset(0f, y), Size(w, tall))
            val hole = w / 13f
            for (i in -1..13) for (row in 0..1) drawRoundRect(
                color.copy(alpha = 0.60f), Offset((i + phase) * hole + hole * 0.2f, if (row == 0) y + tall * 0.06f else y + tall * 0.82f),
                Size(hole * 0.6f, tall * 0.12f), CornerRadius(hole * 0.1f),
            )
            for (i in -1..2) drawRoundRect(
                color.copy(alpha = 0.22f + 0.12f * (i + 1)), Offset((i * 4 + phase * 4f) * hole + hole * 0.3f, y + tall * 0.25f), Size(hole * 3.5f, tall * 0.5f), CornerRadius(hole * 0.2f),
            )
        }
        VizoRadioMotif.BALLOONS -> for (i in 0 until 5) {
            val x = w * (0.30f + i * 0.155f)
            val y = h * (0.30f + (i % 2) * 0.13f) + sin(phase * TURN + i) * h * 0.03f
            val ball = h * (0.12f + (i % 3) * 0.02f)
            drawLine(color.copy(alpha = 0.35f), Offset(x, y + ball), Offset(w * 0.62f, h * 0.88f), thin.width)
            drawOval(color.copy(alpha = 0.35f + i * 0.12f), Offset(x - ball * 0.86f, y - ball), Size(ball * 1.72f, ball * 2.1f))
            drawCircle(Color.White.copy(alpha = 0.55f), ball * 0.17f, Offset(x - ball * 0.32f, y - ball * 0.4f))
        }
        VizoRadioMotif.SNOW -> listOf(Triple(0.72f, 0.40f, 1f), Triple(0.34f, 0.26f, 0.5f), Triple(0.95f, 0.70f, 0.42f)).forEach { (x, y, s) ->
            val from = Offset(w * x, h * y)
            for (k in 0 until 6) {
                val a = k * TURN / 6f + phase * TURN / 6f
                val far = at(a, r * s, from)
                drawLine(color.copy(alpha = 0.85f * (0.4f + s * 0.6f)), from, far, thin.width * 1.4f, StrokeCap.Round)
                val mid = at(a, r * s * 0.62f, from)
                for (d in listOf(-0.6f, 0.6f)) drawLine(color.copy(alpha = 0.7f * (0.4f + s * 0.6f)), mid, at(a + d, r * s * 0.32f, mid), thin.width, StrokeCap.Round)
            }
        }
        VizoRadioMotif.BALL -> {
            drawCircle(color.copy(alpha = 0.18f), r, centre)
            drawCircle(color.copy(alpha = 0.85f), r, centre, style = bold)
            val pent = Path()
            for (k in 0..4) {
                val a = k * TURN / 5f - PI.toFloat() / 2f + phase * TURN / 5f
                val p = at(a, r * 0.42f)
                if (k == 0) pent.moveTo(p.x, p.y) else pent.lineTo(p.x, p.y)
                drawLine(color.copy(alpha = 0.7f), p, at(a, r), thin.width * 1.3f)
            }
            pent.close()
            drawPath(pent, color.copy(alpha = 0.75f))
            for (k in 0 until 3) drawLine(
                color.copy(alpha = 0.35f), Offset(w * (0.06f + k * 0.05f), h * (0.28f + k * 0.13f)), Offset(centre.x - r * 1.25f, h * (0.28f + k * 0.13f)), bold.width, StrokeCap.Round,
            )
        }
        VizoRadioMotif.SPARKS -> listOf(
            Triple(0.70f, 0.40f, 0.95f), Triple(0.90f, 0.20f, 0.38f), Triple(0.48f, 0.22f, 0.42f), Triple(0.92f, 0.66f, 0.32f), Triple(0.30f, 0.42f, 0.22f),
        ).forEachIndexed { i, (x, y, s) -> spark(Offset(w * x, h * y), r * s * (0.86f + 0.14f * cos(phase * TURN + i)), color.copy(alpha = 0.92f - i * 0.1f)) }
        VizoRadioMotif.HEART -> for (k in 2 downTo 0) {
            val s = r * (0.95f + k * 0.34f + 0.05f * sin(phase * TURN))
            val path = Path().apply {
                moveTo(centre.x, centre.y + s * 0.85f)
                cubicTo(centre.x - s * 1.5f, centre.y - s * 0.1f, centre.x - s * 0.75f, centre.y - s * 1.15f, centre.x, centre.y - s * 0.35f)
                cubicTo(centre.x + s * 0.75f, centre.y - s * 1.15f, centre.x + s * 1.5f, centre.y - s * 0.1f, centre.x, centre.y + s * 0.85f)
                close()
            }
            if (k == 0) drawPath(path, color.copy(alpha = 0.9f)) else drawPath(path, color.copy(alpha = 0.42f - k * 0.12f), style = thin)
        }
    }
}

/** A four-pointed star. */
private fun DrawScope.spark(at: Offset, s: Float, color: Color) = drawPath(
    Path().apply {
        moveTo(at.x, at.y - s)
        quadraticTo(at.x, at.y, at.x + s, at.y)
        quadraticTo(at.x, at.y, at.x, at.y + s)
        quadraticTo(at.x, at.y, at.x - s, at.y)
        quadraticTo(at.x, at.y, at.x, at.y - s)
        close()
    },
    color,
)
