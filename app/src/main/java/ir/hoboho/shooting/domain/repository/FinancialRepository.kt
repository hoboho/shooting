package ir.hoboho.shooting.domain.repository

import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionAttempt
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.FinancialPosition
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import kotlinx.coroutines.flow.Flow

/** Source-of-truth API for the rewritten financial subsystem. */
interface FinancialRepository {
    fun observeReceipts(): Flow<List<PettyCashReceipt>>
    fun observeExpenses(): Flow<List<FinancialExpense>>
    fun observeSubmissionCases(): Flow<List<ExpenseSubmissionCase>>
    fun observePosition(): Flow<FinancialPosition>

    suspend fun saveReceipt(receipt: PettyCashReceipt): Long
    suspend fun deleteReceipt(id: Long)
    suspend fun saveExpense(expense: FinancialExpense): Long
    suspend fun deleteExpense(id: Long)

    /** Creates one independent submission case for the selected expense IDs. */
    suspend fun submitExpenses(expenseIds: List<Long>): Long

    /** Records one final company decision; a case closes when every included invoice is decided. */
    suspend fun decideExpense(
        caseId: Long,
        expenseId: Long,
        decision: SubmissionDecision,
        approvedAmountToman: Long? = null,
    )

    /** Applies all selected decisions in one database transaction. */
    suspend fun decideExpenses(decisions: List<ir.hoboho.shooting.domain.finance.ExpenseDecisionRequest>)

    suspend fun getSubmissionHistory(expenseId: Long): List<ExpenseSubmissionAttempt>
}
