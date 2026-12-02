package ir.hoboho.shooting.core.format

import kotlin.math.abs
import ir.hoboho.shooting.domain.model.CurrencyUnit

/**
 * Money and length presentation.
 *
 * **Currency rule:** amounts are stored as integer Toman. They are never stored
 * or computed as floating point, and never silently converted to/from Rial.
 * Grouping is done in plain Kotlin so the formatter is thread-safe and has no
 * locale surprises (DecimalFormat is not thread-safe and follows device locale).
 */
object NumberFormatter {

    const val TOMAN = "تومان"
    const val METER = "متر"
    const val EM_DASH = "—"

    /** "1,800,000" — ASCII, machine-readable. */
    fun formatPlain(value: Long): String {
        val sign = if (value < 0) "-" else ""
        val digits = abs(value).toString()
        return sign + digits.reversed().chunked(3).joinToString(",").reversed()
    }

    /** "۱٬۸۰۰٬۰۰۰" — Persian digits with Persian thousands separators. */
    fun formatPersian(value: Long): String =
        PersianDigits.toPersian(formatPlain(value).replace(',', '٬'))

    /** Converts a stored Toman amount to the selected display unit without rounding. */
    fun toDisplayAmount(amountToman: Long, unit: CurrencyUnit): Long? = when (unit) {
        CurrencyUnit.TOMAN -> amountToman
        CurrencyUnit.RIAL -> runCatching { Math.multiplyExact(amountToman, 10L) }.getOrNull()
    }

    /** Raw digits for a money input field, expressed in the selected unit. */
    fun amountInputValue(amountToman: Long, unit: CurrencyUnit): String? =
        toDisplayAmount(amountToman, unit)?.toString()

    /** Parses an input amount in the selected unit into the Toman storage unit. */
    fun parseAmountToToman(input: String, unit: CurrencyUnit): Long? {
        val entered = parseToman(input) ?: return null
        return when (unit) {
            CurrencyUnit.TOMAN -> entered
            CurrencyUnit.RIAL -> if (entered % 10L == 0L) entered / 10L else null
        }
    }

    /** Formats the numeric part in the selected unit, retaining Persian grouping (U+066C). */
    fun formatMoneyValue(amountToman: Long, unit: CurrencyUnit): String =
        toDisplayAmount(amountToman, unit)?.let(::formatPersian) ?: EM_DASH

    /** "۱٬۸۰۰٬۰۰۰ تومان" or "۱۸٬۰۰۰٬۰۰۰ ریال". */
    fun formatMoney(amountToman: Long, unit: CurrencyUnit): String =
        "${formatMoneyValue(amountToman, unit)} ${unit.label}"

    /** Backward-compatible Toman formatter for non-UI legacy callers. */
    fun formatToman(amountToman: Long): String = formatMoney(amountToman, CurrencyUnit.TOMAN)

    /** Converts an in-progress field value between units only when exact. */
    fun convertAmountInput(input: String, from: CurrencyUnit, to: CurrencyUnit): String? {
        if (input.isBlank()) return ""
        val value = parseToman(input) ?: return null
        if (from == to) return value.toString()
        return when (from) {
            CurrencyUnit.TOMAN -> runCatching { Math.multiplyExact(value, 10L).toString() }.getOrNull()
            CurrencyUnit.RIAL -> if (value % 10L == 0L) (value / 10L).toString() else null
        }
    }

    /** "۵۲۰ متر" */
    fun formatMeters(meters: Int): String = "${formatPersian(meters.toLong())} $METER"

    /** "۵۲۰" (Persian digits, no unit). */
    fun formatMetersValue(meters: Int): String = formatPersian(meters.toLong())

    fun formatInteger(value: Int): String = formatPersian(value.toLong())

    /** Parses user input (Persian or ASCII digits) into a non-negative integer. */
    fun parseNonNegativeInt(input: String): Int? {
        if (input.contains('-')) return null
        val normalized = PersianDigits.normalizeNumberInput(input)
        if (normalized.isEmpty()) return null
        val value = normalized.toLongOrNull() ?: return null
        return if (value in 0..Int.MAX_VALUE) value.toInt() else null
    }

    /** Parses user input into an integer Toman amount. Never produces a fraction. */
    fun parseToman(input: String): Long? {
        if (input.contains('-')) return null
        val normalized = PersianDigits.normalizeNumberInput(input)
        if (normalized.isEmpty()) return null
        val value = normalized.toLongOrNull() ?: return null
        return if (value >= 0) value else null
    }
}
