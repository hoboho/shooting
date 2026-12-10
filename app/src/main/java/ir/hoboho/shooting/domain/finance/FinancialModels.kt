package ir.hoboho.shooting.domain.finance

/**
 * Financial records are intentionally independent: an expense is never linked
 * to the petty-cash receipt that happened to fund it.
 */
data class PettyCashReceipt(
    val id: Long,
    val dateEpochDay: Long,
    val amountToman: Long,
    val description: String,
    val uuid: String = "",
    val createdAtEpochMilli: Long = 0L,
    val updatedAtEpochMilli: Long = 0L,
)

enum class ExpenseDecisionStatus {
    READY_TO_SUBMIT,
    SUBMITTED,
    APPROVED,
    REJECTED,
}

data class FinancialExpense(
    val id: Long,
    val dateEpochDay: Long,
    /** The current operational amount. On partial approval this is replaced by the approved amount. */
    val amountToman: Long,
    val description: String,
    val status: ExpenseDecisionStatus = ExpenseDecisionStatus.READY_TO_SUBMIT,
    val uuid: String = "",
    val createdAtEpochMilli: Long = 0L,
    val updatedAtEpochMilli: Long = 0L,
    val invoiceNumber: String = "",
)

enum class SubmissionCaseStatus { OPEN, CLOSED }

data class ExpenseSubmissionCase(
    val id: Long,
    val createdAtEpochMilli: Long,
    val expenseIds: List<Long>,
    val status: SubmissionCaseStatus = SubmissionCaseStatus.OPEN,
    val uuid: String = "",
    val closedAtEpochMilli: Long? = null,
)

enum class SubmissionDecision { APPROVED, REJECTED }

/** One item in an atomic batch of company decisions. */
data class ExpenseDecisionRequest(
    val caseId: Long,
    val expenseId: Long,
    val decision: SubmissionDecision,
    val approvedAmountToman: Long? = null,
)

data class ExpenseSubmissionAttempt(
    val id: Long,
    val caseId: Long,
    val expenseId: Long,
    val submittedAtEpochMilli: Long,
    val decidedAtEpochMilli: Long? = null,
    val decision: SubmissionDecision? = null,
    val uuid: String = "",
)

data class FinancialPosition(
    val totalReceivedToman: Long,
    val totalApprovedExpensesToman: Long,
) {
    val cashboxBalanceToman: Long
        get() = Math.subtractExact(totalReceivedToman, totalApprovedExpensesToman)
}

/** Pure financial rules; persistence and UI must delegate calculations here. */
object FinancialRules {

    fun position(
        receipts: Iterable<PettyCashReceipt>,
        expenses: Iterable<FinancialExpense>,
    ): FinancialPosition {
        val received = receipts.fold(0L) { total, receipt ->
            require(receipt.amountToman > 0L) { "Petty-cash receipt must be positive" }
            Math.addExact(total, receipt.amountToman)
        }
        val approved = expenses.asSequence()
            .filter { it.status == ExpenseDecisionStatus.APPROVED }
            .fold(0L) { total, expense ->
                require(expense.amountToman > 0L) { "Expense amount must be positive" }
                Math.addExact(total, expense.amountToman)
            }
        return FinancialPosition(received, approved)
    }

    /** Stable oldest-first ordering; id is the deterministic tie-breaker. */
    fun oldestFirst(expenses: Iterable<FinancialExpense>): List<FinancialExpense> =
        expenses.sortedWith(compareBy<FinancialExpense> { it.dateEpochDay }.thenBy { it.id })

    fun validateSubmission(
        expenses: List<FinancialExpense>,
        selectedExpenseIds: List<Long>,
        activeExpenseIds: Set<Long>,
    ): List<String> {
        val errors = mutableListOf<String>()
        if (selectedExpenseIds.isEmpty()) errors += "At least one expense is required"
        if (selectedExpenseIds.distinct().size != selectedExpenseIds.size) {
            errors += "An expense cannot appear twice in one submission"
        }
        val byId = expenses.associateBy { it.id }
        selectedExpenseIds.forEach { id ->
            val expense = byId[id]
            if (expense == null) errors += "Unknown expense: $id"
            else if (expense.status != ExpenseDecisionStatus.READY_TO_SUBMIT &&
                expense.status != ExpenseDecisionStatus.REJECTED
            ) errors += "Expense is not eligible for submission: $id"
            if (id in activeExpenseIds) errors += "Expense already belongs to an active submission: $id"
        }
        return errors
    }

    /**
     * Applies the company's final decision. Partial approval replaces the
     * operational amount; rejected/unapproved values never enter the cashbox.
     */
    fun applyDecision(
        expense: FinancialExpense,
        decision: SubmissionDecision,
        approvedAmountToman: Long? = null,
    ): FinancialExpense {
        return when (decision) {
            SubmissionDecision.APPROVED -> {
                val approved = approvedAmountToman ?: expense.amountToman
                require(approved > 0L && approved <= expense.amountToman) {
                    "Approved amount must be positive and cannot exceed the submitted amount"
                }
                expense.copy(amountToman = approved, status = ExpenseDecisionStatus.APPROVED)
            }
            SubmissionDecision.REJECTED -> {
                require(approvedAmountToman == null) { "A rejected expense cannot have an approved amount" }
                expense.copy(status = ExpenseDecisionStatus.REJECTED)
            }
        }
    }

    /** A case closes only after every included expense has a final decision. */
    fun updateCaseStatus(
        submissionCase: ExpenseSubmissionCase,
        expenses: Iterable<FinancialExpense>,
    ): ExpenseSubmissionCase {
        val byId = expenses.associateBy { it.id }
        val allDecided = submissionCase.expenseIds.isNotEmpty() &&
            submissionCase.expenseIds.all { id ->
                byId[id]?.status in setOf(ExpenseDecisionStatus.APPROVED, ExpenseDecisionStatus.REJECTED)
            }
        return submissionCase.copy(
            status = if (allDecided) SubmissionCaseStatus.CLOSED else SubmissionCaseStatus.OPEN,
        )
    }
}
