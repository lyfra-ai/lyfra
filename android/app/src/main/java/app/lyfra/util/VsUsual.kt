package app.lyfra.util

import kotlin.math.roundToInt

/**
 * Says how a reading compares with the person's own usual value in plain words, e.g. "14% below your usual".
 * A bare "-14%" left people asking "minus 14 of what?".
 */
object VsUsual {
    /** [value] against [usual] as a percentage, for readings like HRV. */
    fun percent(value: Double, usual: Double): String {
        val p = ((value / usual - 1) * 100).roundToInt()
        return when { p > 0 -> "$p% above your usual"; p < 0 -> "${-p}% below your usual"; else -> "your usual" }
    }

    /** [value] against [usual] in the reading's own [unit], for readings like resting heart rate. */
    fun amount(value: Double, usual: Double, unit: String): String {
        val d = (value - usual).roundToInt()
        return when { d > 0 -> "$d $unit above your usual"; d < 0 -> "${-d} $unit below your usual"; else -> "your usual" }
    }
}
