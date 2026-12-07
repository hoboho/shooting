package ir.hoboho.shooting.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface PettyCashReceiptDao {
    @Query("SELECT * FROM petty_cash_receipts ORDER BY dateEpochDay ASC, id ASC")
    fun observeAllOldestFirst(): Flow<List<PettyCashReceiptEntity>>

    @Query("SELECT * FROM petty_cash_receipts ORDER BY dateEpochDay ASC, id ASC")
    suspend fun getAllOldestFirst(): List<PettyCashReceiptEntity>

    @Query("SELECT COALESCE(SUM(amountToman), 0) FROM petty_cash_receipts")
    fun observeTotalReceived(): Flow<Long>

    @Query("SELECT COALESCE(SUM(amountToman), 0) FROM petty_cash_receipts")
    suspend fun getTotalReceived(): Long

    @Query("SELECT * FROM petty_cash_receipts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PettyCashReceiptEntity?

    @Query("SELECT * FROM petty_cash_receipts WHERE uuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): PettyCashReceiptEntity?

    @Upsert
    suspend fun upsert(receipt: PettyCashReceiptEntity): Long

    @Query("DELETE FROM petty_cash_receipts WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM petty_cash_receipts")
    suspend fun deleteAll()
}

@Dao
interface FinancialExpenseDao {
    @Query("SELECT * FROM financial_expenses ORDER BY dateEpochDay ASC, id ASC")
    fun observeAllOldestFirst(): Flow<List<FinancialExpenseEntity>>

    @Query("SELECT * FROM financial_expenses ORDER BY dateEpochDay ASC, id ASC")
    suspend fun getAllOldestFirst(): List<FinancialExpenseEntity>

    @Query("SELECT COALESCE(SUM(amountToman), 0) FROM financial_expenses WHERE status = 'APPROVED'")
    fun observeTotalApproved(): Flow<Long>

    @Query("SELECT COALESCE(SUM(amountToman), 0) FROM financial_expenses WHERE status = 'APPROVED'")
    suspend fun getTotalApproved(): Long

    @Query("SELECT * FROM financial_expenses WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): FinancialExpenseEntity?

    @Query("SELECT * FROM financial_expenses WHERE uuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): FinancialExpenseEntity?

    @Query("SELECT * FROM financial_expenses WHERE status = 'APPROVED' ORDER BY dateEpochDay ASC, id ASC")
    suspend fun getApprovedOldestFirst(): List<FinancialExpenseEntity>

    @Upsert
    suspend fun upsert(expense: FinancialExpenseEntity): Long

    @Query("UPDATE financial_expenses SET status = :status, amountToman = :amountToman, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateDecision(id: Long, status: String, amountToman: Long, updatedAt: Long)

    @Query("DELETE FROM financial_expenses WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("UPDATE financial_expenses SET status = 'READY_TO_SUBMIT'")
    suspend fun resetAllToReady()

    @Query("DELETE FROM financial_expenses")
    suspend fun deleteAll()
}

@Dao
interface ExpenseSubmissionDao {
    @Query("SELECT * FROM expense_submission_cases ORDER BY createdAt DESC, id DESC")
    fun observeCases(): Flow<List<ExpenseSubmissionCaseEntity>>

    @Query("SELECT * FROM expense_submission_cases ORDER BY createdAt DESC, id DESC")
    suspend fun getCases(): List<ExpenseSubmissionCaseEntity>

    @Query("SELECT * FROM expense_submission_cases WHERE id = :id LIMIT 1")
    suspend fun getCase(id: Long): ExpenseSubmissionCaseEntity?

    @Query("SELECT * FROM expense_submission_cases WHERE uuid = :uuid LIMIT 1")
    suspend fun getCaseByUuid(uuid: String): ExpenseSubmissionCaseEntity?

    @Upsert
    suspend fun upsertCase(entity: ExpenseSubmissionCaseEntity): Long

    @Insert
    suspend fun insertCase(entity: ExpenseSubmissionCaseEntity): Long

    @Query("UPDATE expense_submission_cases SET status = :status, closedAt = :closedAt WHERE id = :id")
    suspend fun updateCaseStatus(id: Long, status: String, closedAt: Long?)

    @Query("SELECT * FROM expense_submission_items WHERE caseId = :caseId ORDER BY id ASC")
    suspend fun getItems(caseId: Long): List<ExpenseSubmissionItemEntity>

    @Query("SELECT * FROM expense_submission_items WHERE caseId = :caseId AND expenseId = :expenseId LIMIT 1")
    suspend fun getItem(caseId: Long, expenseId: Long): ExpenseSubmissionItemEntity?

    @Query("SELECT * FROM expense_submission_items ORDER BY id ASC")
    suspend fun getAllItems(): List<ExpenseSubmissionItemEntity>

    @Query("SELECT * FROM expense_submission_items ORDER BY id ASC")
    fun observeAllItems(): Flow<List<ExpenseSubmissionItemEntity>>

    @Query("SELECT * FROM expense_submission_attempts ORDER BY submittedAt ASC, id ASC")
    suspend fun getAllAttempts(): List<ExpenseSubmissionAttemptEntity>

    @Query("SELECT * FROM expense_submission_attempts ORDER BY submittedAt ASC, id ASC")
    fun observeAllAttempts(): Flow<List<ExpenseSubmissionAttemptEntity>>

    @Insert
    suspend fun insertItems(items: List<ExpenseSubmissionItemEntity>): List<Long>

    @Query("""
        SELECT DISTINCT i.expenseId
        FROM expense_submission_items i
        INNER JOIN expense_submission_cases c ON c.id = i.caseId
        WHERE c.status = 'OPEN'
    """)
    suspend fun getExpenseIdsInOpenCases(): List<Long>

    @Query("SELECT * FROM expense_submission_attempts WHERE uuid = :uuid LIMIT 1")
    suspend fun getAttemptByUuid(uuid: String): ExpenseSubmissionAttemptEntity?

    @Query("SELECT * FROM expense_submission_attempts WHERE expenseId = :expenseId ORDER BY submittedAt ASC, id ASC")
    suspend fun getAttemptsForExpense(expenseId: Long): List<ExpenseSubmissionAttemptEntity>

    @Query("SELECT * FROM expense_submission_attempts WHERE caseId = :caseId ORDER BY submittedAt ASC, id ASC")
    suspend fun getAttemptsForCase(caseId: Long): List<ExpenseSubmissionAttemptEntity>

    @Insert
    suspend fun insertAttempts(attempts: List<ExpenseSubmissionAttemptEntity>): List<Long>

    @Query("UPDATE expense_submission_attempts SET decision = :decision, decidedAt = :decidedAt WHERE id = :id")
    suspend fun recordDecision(id: Long, decision: String, decidedAt: Long)

    @Query("DELETE FROM expense_submission_items")
    suspend fun deleteAllItems()

    @Query("DELETE FROM expense_submission_attempts")
    suspend fun deleteAllAttempts()

    @Query("DELETE FROM expense_submission_cases")
    suspend fun deleteAllCases()
}
