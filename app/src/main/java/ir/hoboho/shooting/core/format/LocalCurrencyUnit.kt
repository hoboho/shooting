package ir.hoboho.shooting.core.format

import androidx.compose.runtime.staticCompositionLocalOf
import ir.hoboho.shooting.domain.model.CurrencyUnit

/** App-wide display/input currency. The underlying ledger remains denominated in Toman. */
val LocalCurrencyUnit = staticCompositionLocalOf { CurrencyUnit.TOMAN }
