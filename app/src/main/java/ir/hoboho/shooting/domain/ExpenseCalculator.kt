package ir.hoboho.shooting.domain

import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.Expense

/** Financial totals are derived from approved expenses and actual company receipts. */
object ExpenseCalculator {
    fun overview(expenses: List<Expense>, payments: List<CompanyPayment> = emptyList()): ExpenseOverview {
        val total = expenses.asSequence().filter { it.companyApproved }.fold(0L) { sum, expense -> Math.addExact(sum, expense.amountToman) }
        val received = payments.fold(0L) { sum, payment -> Math.addExact(sum, payment.amountToman) }
        return ExpenseOverview(totalExpensesToman = total, totalReceivedToman = received,
            outstandingToman = Math.subtractExact(total, received))
    }
}

data class ExpenseOverview(
    val totalExpensesToman: Long = 0L,
    val totalReceivedToman: Long = 0L,
    val outstandingToman: Long = 0L,
)
