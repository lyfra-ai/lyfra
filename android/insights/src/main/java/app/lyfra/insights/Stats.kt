package app.lyfra.insights

import kotlin.math.sqrt

object Stats {
    fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    fun stdev(xs: List<Double>): Double? {
        if (xs.size < 2) return null
        val m = xs.average()
        return sqrt(xs.sumOf { (it - m) * (it - m) } / (xs.size - 1))
    }

    private fun ranks(xs: List<Double>): List<Double> {
        val idx = xs.indices.sortedBy { xs[it] }
        val r = DoubleArray(xs.size)
        var i = 0
        while (i < idx.size) {
            var j = i
            while (j + 1 < idx.size && xs[idx[j + 1]] == xs[idx[i]]) j++
            val avg = (i + j) / 2.0 + 1
            for (k in i..j) r[idx[k]] = avg
            i = j + 1
        }
        return r.toList()
    }

    /** Spearman rank correlation; null if fewer than 3 pairs or no variance. */
    fun spearman(x: List<Double>, y: List<Double>): Double? {
        if (x.size != y.size || x.size < 3) return null
        val rx = ranks(x); val ry = ranks(y)
        val mx = rx.average(); val my = ry.average()
        var num = 0.0; var dx = 0.0; var dy = 0.0
        for (i in rx.indices) { num += (rx[i] - mx) * (ry[i] - my); dx += (rx[i] - mx) * (rx[i] - mx); dy += (ry[i] - my) * (ry[i] - my) }
        if (dx == 0.0 || dy == 0.0) return null
        return num / sqrt(dx * dy)
    }
}
