package ir.hoboho.shooting.domain

import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.Expense

/** The aggregate cashbox balance is receipts received minus company-approved expenses. */
object ExpenseCalculator {
    fun overview(expenses: List<Expense>, payments: List<CompanyPayment> = emptyList()): ExpenseOverview {
        val total = expenses.asSequence().filter { it.companyApproved }.fold(0L) { sum, expense -> Math.addExact(sum, expense.amountToman) }
        val received = payments.fold(0L) { sum, payment -> Math.addExact(sum, payment.amountToman) }
        return ExpenseOverview(totalExpensesToman = total, totalReceivedToman = received,
            outstandingToman = Math.subtractExact(received, total))
    }
}

data class ExpenseOverview(
    val totalExpensesToman: Long = 0L,
    val totalReceivedToman: Long = 0L,
    val outstandingToman: Long = 0L,
)
