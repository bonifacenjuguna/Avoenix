package com.avoenix.app.overlay

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Pure geometry helpers. Nothing here can throw on an empty range or a window larger than the screen. */
internal object Geo {

    /** Like coerceIn, but never throws when hi < lo: the low bound wins. */
    fun clamp(v: Int, lo: Int, hi: Int): Int = if (hi < lo) lo else if (v < lo) lo else if (v > hi) hi else v
    fun clamp(v: Float, lo: Float, hi: Float): Float = if (hi < lo) lo else if (v < lo) lo else if (v > hi) hi else v

    /** Scale factor limits that keep a w x h box inside [minW..maxW] x [minH..maxH] with its aspect ratio. */
    fun scaleLimits(w: Float, h: Float, minW: Float, maxW: Float, minH: Float, maxH: Float): Pair<Float, Float> {
        if (w <= 0f || h <= 0f) return 1f to 1f
        val lo = max(minW / w, minH / h)
        val hi = min(maxW / w, maxH / h)
        return if (lo <= hi) lo to hi else 1f to 1f
    }

    /** Proportional scale for a corner drag: projects the drag onto the diagonal. */
    fun cornerScale(dx: Float, dy: Float, signX: Int, signY: Int, w: Float, h: Float): Float {
        val d = w * w + h * h
        return if (d <= 0f) 1f else 1f + (dx * signX * w + dy * signY * h) / d
    }

    /** One bubble of the quick-action ring. Angles are in degrees, 0 = right, 90 = down (screen coordinates). */
    class RingPt(val x: Int, val y: Int, val ring: Int, val angle: Double, val radius: Double, val centre: Double)

    private class Arc(val start: Double, val len: Double)

    private fun norm(a: Double): Double = ((a % 360.0) + 360.0) % 360.0

    /** Which whole-degree directions put a bubble centre at distance [r] from (cx, cy) fully inside the bounds. */
    private fun feasible(cx: Int, cy: Int, r: Double, l: Int, t: Int, rt: Int, b: Int, m: Int): BooleanArray =
        BooleanArray(360) { i ->
            val a = Math.toRadians(i.toDouble())
            val x = cx + r * cos(a); val y = cy + r * sin(a)
            x >= l + m && x <= rt - m && y >= t + m && y <= b - m
        }

    /** Contiguous runs of true in a circular boolean array. */
    private fun arcs(ok: BooleanArray): List<Arc> {
        if (ok.all { it }) return listOf(Arc(0.0, 360.0))
        val first = ok.indexOfFirst { !it }
        if (first < 0) return emptyList()
        val res = ArrayList<Arc>()
        var i = 0
        while (i < 360) {
            val idx = (first + 1 + i) % 360
            if (ok[idx]) {
                var j = i
                while (j < 360 && ok[(first + 1 + j) % 360]) j++
                res += Arc(idx.toDouble(), (j - i - 1).toDouble())
                i = j
            } else i++
        }
        return res
    }

    /**
     * Lays out quick-action bubbles on one or more arcs around an orb so that no two bubbles ever touch and
     * every bubble stays on screen.
     *
     * The ring only uses the directions that really fit: mid-screen that is a half ring (180 degrees) opened
     * toward the screen centre, beside an edge it is the half that faces inward, in a corner the quarter that
     * stays on screen. The radius grows just enough to hold all bubbles; if one arc cannot, the remainder go on
     * a second (and third) arc one bubble-spacing further out, so neighbours are always at least
     * bubble + gap apart. All sizes share one unit (pixels in the overlay, dp in the preview).
     */
    fun ring(
        cx: Int, cy: Int, count: Int, orbRadius: Float, bubble: Float, gap: Float,
        left: Int, top: Int, right: Int, bottom: Int, margin: Int, towardX: Int, towardY: Int,
        minRadius: Float = 0f
    ): List<RingPt> {
        if (count <= 0) return emptyList()
        val spacing = (bubble + gap).toDouble()
        val dx = (towardX - cx).toDouble(); val dy = (towardY - cy).toDouble()
        val pref = if (hypot(dx, dy) < 1.0) -90.0 else Math.toDegrees(atan2(dy, dx))
        val out = ArrayList<RingPt>(count)
        var remaining = count
        var r = maxOf(orbRadius + bubble / 2.0 + gap + 4.0, minRadius.toDouble())   // a wide, calm arc, never a tight clump
        var ringIdx = 0

        class Plan(val r: Double, val arc: Arc, val usable: Double, val centreRel: Double, val cap: Int)

        fun planAt(rr: Double): Plan? {
            val list = arcs(feasible(cx, cy, rr, left, top, right, bottom, margin))
            if (list.isEmpty()) return null
            val containing = list.filter { norm(pref - it.start) <= it.len }
            val arc = containing.maxByOrNull { it.len } ?: list.maxByOrNull { it.len } ?: return null
            val usable = min(arc.len, 180.0)
            var rel = norm(pref - arc.start)
            if (rel > arc.len) rel = if (rel - arc.len < 360.0 - rel) arc.len else 0.0
            val centreRel = clamp(rel.toFloat(), (usable / 2).toFloat(), (arc.len - usable / 2).toFloat()).toDouble()
            val stepMin = Math.toDegrees(2.0 * asin(min(1.0, spacing / (2.0 * rr))))
            val cap = if (usable <= 0.0) 1 else (usable / stepMin + 1e-6).toInt() + 1
            return Plan(rr, arc, usable, centreRel, cap)
        }

        while (remaining > 0 && ringIdx < 4) {
            var chosen: Plan? = null
            var best: Plan? = null
            var rr = r
            val maxR = r + spacing * 2.4
            while (rr <= maxR) {
                val p = planAt(rr)
                if (p != null) {
                    if (p.cap >= remaining) { chosen = p; break }
                    if (best == null || p.cap > best.cap) best = p
                }
                rr += spacing / 10.0
            }
            val plan = chosen ?: best ?: break
            val k = min(remaining, plan.cap)
            val stepMin = Math.toDegrees(2.0 * asin(min(1.0, spacing / (2.0 * plan.r))))
            val step = if (k == 1) 0.0 else min(plan.usable / (k - 1), stepMin * 1.6)
            val centre = plan.arc.start + plan.centreRel
            for (j in 0 until k) {
                val a = centre - step * (k - 1) / 2.0 + step * j
                val rad = Math.toRadians(a)
                out += RingPt(
                    (cx + plan.r * cos(rad)).toInt(), (cy + plan.r * sin(rad)).toInt(),
                    ringIdx, a, plan.r, centre
                )
            }
            remaining -= k
            r = plan.r + spacing
            ringIdx++
        }

        // Last resort on a screen too small for the ring: keep bubbles inside the bounds, spaced along one line.
        var extra = 0
        while (out.size < count) {
            val rad = Math.toRadians(pref)
            val rr = r + extra * spacing
            out += RingPt(
                clamp((cx + rr * cos(rad)).toInt(), left + margin, right - margin),
                clamp((cy + rr * sin(rad)).toInt(), top + margin, bottom - margin),
                ringIdx, pref, rr, pref
            )
            extra++
        }
        return out
    }
}
