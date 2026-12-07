package ir.hoboho.shooting.domain.finance

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FinancialRulesTest {

    @Test
    fun onlyApprovedExpensesReduceAggregatePettyCash() {
        val receipts = listOf(
            PettyCashReceipt(1, 10, 10_000_000L, "advance 1"),
            PettyCashReceipt(2, 11, 10_000_000L, "advance 2"),
            PettyCashReceipt(3, 12, 10_000_000L, "advance 3"),
            PettyCashReceipt(4, 13, 10_000_000L, "advance 4"),
        )
        val expenses = listOf(
            FinancialExpense(1, 20, 20_000_000L, "approved", ExpenseDecisionStatus.APPROVED),
            FinancialExpense(2, 21, 3_000_000L, "rejected", ExpenseDecisionStatus.REJECTED),
        )

        val position = FinancialRules.position(receipts, expenses)

        assertThat(position.totalReceivedToman).isEqualTo(40_000_000L)
        assertThat(position.totalApprovedExpensesToman).isEqualTo(20_000_000L)
        assertThat(position.cashboxBalanceToman).isEqualTo(20_000_000L)
    }

    @Test
    fun oldestFirstUsesIdAsStableTieBreaker() {
        val rows = listOf(
            FinancialExpense(3, 12, 1, "newer"),
            FinancialExpense(2, 10, 1, "same date second"),
            FinancialExpense(1, 10, 1, "same date first"),
        )

        assertThat(FinancialRules.oldestFirst(rows).map { it.id }).containsExactly(1L, 2L, 3L).inOrder()
    }

    @Test
    fun partialApprovalReplacesOperationalAmount() {
        val submitted = FinancialExpense(7, 10, 900_000L, "invoice", ExpenseDecisionStatus.SUBMITTED)

        val approved = FinancialRules.applyDecision(
            submitted,
            SubmissionDecision.APPROVED,
            approvedAmountToman = 600_000L,
        )

        assertThat(approved.amountToman).isEqualTo(600_000L)
        assertThat(approved.status).isEqualTo(ExpenseDecisionStatus.APPROVED)
    }

    @Test
    fun rejectedExpenseDoesNotEnterApprovedBalanceAndCanRemainEditable() {
        val submitted = FinancialExpense(7, 10, 900_000L, "invoice", ExpenseDecisionStatus.SUBMITTED)

        val rejected = FinancialRules.applyDecision(submitted, SubmissionDecision.REJECTED)

        assertThat(rejected.id).isEqualTo(submitted.id)
        assertThat(rejected.amountToman).isEqualTo(900_000L)
        assertThat(rejected.status).isEqualTo(ExpenseDecisionStatus.REJECTED)
        assertThat(FinancialRules.position(emptyList(), listOf(rejected)).totalApprovedExpensesToman)
            .isEqualTo(0L)
    }

    @Test
    fun submissionCaseStaysOpenUntilEveryExpenseHasFinalDecision() {
        val submission = ExpenseSubmissionCase(1, 100, listOf(1, 2))
        val partiallyDecided = listOf(
            FinancialExpense(1, 10, 100, "one", ExpenseDecisionStatus.APPROVED),
            FinancialExpense(2, 11, 200, "two", ExpenseDecisionStatus.SUBMITTED),
        )
        val fullyDecided = partiallyDecided.map {
            if (it.id == 2L) it.copy(status = ExpenseDecisionStatus.REJECTED) else it
        }

        assertThat(FinancialRules.updateCaseStatus(submission, partiallyDecided).status)
            .isEqualTo(SubmissionCaseStatus.OPEN)
        assertThat(FinancialRules.updateCaseStatus(submission, fullyDecided).status)
            .isEqualTo(SubmissionCaseStatus.CLOSED)
    }

    @Test
    fun receiptFundingIsNotPartOfExpenseSubmissionValidation() {
        val expenses = listOf(
            FinancialExpense(1, 10, 100, "old", ExpenseDecisionStatus.READY_TO_SUBMIT),
            FinancialExpense(2, 11, 200, "new", ExpenseDecisionStatus.REJECTED),
        )

        assertThat(FinancialRules.validateSubmission(expenses, listOf(1, 2), emptySet())).isEmpty()
    }
}
