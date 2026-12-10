package ir.hoboho.shooting.domain

import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.Expense
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpenseCalculatorTest {
    @Test
    fun overviewSubtractsApprovedExpensesFromAggregateReceipts() {
        val expenses = listOf(
            Expense(dateEpochDay = 20_000L, categoryId = 1L, amountToman = 1_000_000L, companyApproved = true),
            Expense(dateEpochDay = 20_001L, categoryId = 1L, amountToman = 500_000L, companyApproved = true),
            Expense(dateEpochDay = 20_002L, categoryId = 1L, amountToman = 900_000L, companyApproved = false),
        )
        val receipts = listOf(
            CompanyPayment(amountToman = 400_000L, dateEpochDay = 20_010L),
            CompanyPayment(amountToman = 300_000L, dateEpochDay = 20_011L),
        )
        val overview = ExpenseCalculator.overview(expenses, receipts)
        assertEquals(1_500_000L, overview.totalExpensesToman)
        assertEquals(700_000L, overview.totalReceivedToman)
        assertEquals(-800_000L, overview.outstandingToman)
    }

    @Test
    fun overview_allowsReceiptsToExceedExpenses() {
        val expenses = listOf(Expense(dateEpochDay = 20_000L, categoryId = 1L, amountToman = 500L))
        val receipts = listOf(CompanyPayment(amountToman = 800L, dateEpochDay = 20_001L))
        val overview = ExpenseCalculator.overview(expenses, receipts)
        assertEquals(300L, overview.outstandingToman)
    }
}
