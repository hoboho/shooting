package ir.hoboho.shooting.data.repository

import androidx.room.withTransaction
import ir.hoboho.shooting.core.common.Clock
import ir.hoboho.shooting.core.common.NotFoundException
import ir.hoboho.shooting.data.local.ExpenseSubmissionAttemptEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionCaseEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionDao
import ir.hoboho.shooting.data.local.ExpenseSubmissionItemEntity
import ir.hoboho.shooting.data.local.FinancialExpenseDao
import ir.hoboho.shooting.data.local.FinancialExpenseEntity
import ir.hoboho.shooting.data.local.PettyCashReceiptDao
import ir.hoboho.shooting.data.local.PettyCashReceiptEntity
import ir.hoboho.shooting.data.local.ShootingDatabase
import ir.hoboho.shooting.data.mapper.toFinanceDomain
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.FinancialRules
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.domain.repository.FinancialRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FinancialRepositoryImpl @Inject constructor(
    private val db: ShootingDatabase,
    private val receiptDao: PettyCashReceiptDao,
    private val expenseDao: FinancialExpenseDao,
    private val submissionDao: ExpenseSubmissionDao,
    private val clock: Clock,
) : FinancialRepository {

    override fun observeReceipts() =
        receiptDao.observeAllOldestFirst().map { rows -> rows.map { it.toFinanceDomain() } }

    override fun observeExpenses() =
        expenseDao.observeAllOldestFirst().map { rows -> rows.map { it.toFinanceDomain() } }

    override fun observeSubmissionCases(): Flow<List<ExpenseSubmissionCase>> =
        combine(submissionDao.observeCases(), submissionDao.observeAllItems()) { cases, items ->
            cases.map { case ->
                case.toFinanceDomain(items.filter { it.caseId == case.id }.map { it.expenseId })
            }
        }

    override fun observePosition() = combine(
        receiptDao.observeTotalReceived(),
        expenseDao.observeTotalApproved(),
    ) { received, approved ->
        ir.hoboho.shooting.domain.finance.FinancialPosition(received, approved)
    }

    override suspend fun saveReceipt(receipt: ir.hoboho.shooting.domain.finance.PettyCashReceipt): Long =
        db.withTransaction {
            require(receipt.amountToman > 0L) { "Petty-cash receipt must be positive" }
            val existing = receipt.id.takeIf { it > 0L }?.let { receiptDao.getById(it) }
            if (receipt.id > 0L && existing == null) throw NotFoundException("petty-cash receipt ${receipt.id}")
            val now = clock.nowEpochMilli()
            receiptDao.upsert(
                PettyCashReceiptEntity(
                    id = existing?.id ?: 0L,
                    uuid = existing?.uuid ?: receipt.uuid.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString(),
                    dateEpochDay = receipt.dateEpochDay,
                    amountToman = receipt.amountToman,
                    description = receipt.description.trim(),
                    createdAt = existing?.createdAt ?: now,
                    updatedAt = now,
                ),
            )
        }

    override suspend fun deleteReceipt(id: Long) = db.withTransaction {
        if (receiptDao.getById(id) == null) throw NotFoundException("petty-cash receipt $id")
        receiptDao.deleteById(id)
    }

    override suspend fun saveExpense(expense: FinancialExpense): Long = db.withTransaction {
        require(expense.amountToman > 0L) { "Expense amount must be positive" }
        val existing = expense.id.takeIf { it > 0L }?.let { expenseDao.getById(it) }
        if (expense.id > 0L && existing == null) throw NotFoundException("expense ${expense.id}")
        // Submitted invoices remain editable from the expense list; preserve their
        // SUBMITTED state and pending submission attempt so the case can still be decided.
        val now = clock.nowEpochMilli()
        val status = when (existing?.status) {
            ExpenseDecisionStatus.REJECTED.name -> ExpenseDecisionStatus.READY_TO_SUBMIT.name
            null -> ExpenseDecisionStatus.READY_TO_SUBMIT.name
            else -> existing.status
        }
        expenseDao.upsert(
            FinancialExpenseEntity().apply {
                id = existing?.id ?: 0L
                uuid = existing?.uuid ?: expense.uuid.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
                dateEpochDay = expense.dateEpochDay
                amountToman = expense.amountToman
                description = expense.description.trim()
                invoiceNumber = expense.invoiceNumber.trim()
                this.status = status
                createdAt = existing?.createdAt ?: now
                updatedAt = now
            },
        )
    }

    override suspend fun deleteExpense(id: Long) = db.withTransaction {
        if (expenseDao.getById(id) == null) throw NotFoundException("expense $id")
        val affectedCaseIds = submissionDao.getAllItems()
            .filter { it.expenseId == id }
            .map { it.caseId }
            .distinct()
        expenseDao.deleteById(id)
        val allItems = submissionDao.getAllItems()
        val allExpenses = expenseDao.getAllOldestFirst().map { it.toFinanceDomain() }
        val byId = allExpenses.associateBy { it.id }
        affectedCaseIds.forEach { caseId ->
            val case = submissionDao.getCase(caseId) ?: return@forEach
            if (case.status == SubmissionCaseStatus.OPEN.name) {
                val remainingIds = allItems.filter { it.caseId == caseId }.map { it.expenseId }
                val remaining = remainingIds.mapNotNull { byId[it] }
                val status = if (remaining.all {
                        it.status == ExpenseDecisionStatus.APPROVED ||
                            it.status == ExpenseDecisionStatus.REJECTED
                    }) SubmissionCaseStatus.CLOSED.name else SubmissionCaseStatus.OPEN.name
                submissionDao.updateCaseStatus(
                    id = caseId,
                    status = status,
                    closedAt = if (status == SubmissionCaseStatus.CLOSED.name) clock.nowEpochMilli() else null,
                )
            }
        }
    }

    override suspend fun submitExpenses(expenseIds: List<Long>): Long = db.withTransaction {
        val allExpenses = expenseDao.getAllOldestFirst().map { it.toFinanceDomain() }
        val activeIds = submissionDao.getExpenseIdsInOpenCases().toSet()
        val errors = FinancialRules.validateSubmission(allExpenses, expenseIds, activeIds)
        require(errors.isEmpty()) { errors.joinToString("; ") }
        val now = clock.nowEpochMilli()
        val caseId = submissionDao.insertCase(
            ExpenseSubmissionCaseEntity(
                uuid = UUID.randomUUID().toString(),
                createdAt = now,
                status = SubmissionCaseStatus.OPEN.name,
            ),
        )
        val selected = FinancialRules.oldestFirst(
            expenseIds.map { id -> allExpenses.first { it.id == id } },
        )
        submissionDao.insertItems(selected.map { expense ->
            ExpenseSubmissionItemEntity(caseId = caseId, expenseId = expense.id, createdAt = now)
        })
        submissionDao.insertAttempts(selected.map { expense ->
            ExpenseSubmissionAttemptEntity(
                uuid = UUID.randomUUID().toString(),
                caseId = caseId,
                expenseId = expense.id,
                submittedAt = now,
            )
        })
        selected.forEach { expense ->
            val entity = expenseDao.getById(expense.id) ?: throw NotFoundException("expense ${expense.id}")
            expenseDao.updateDecision(
                id = entity.id,
                status = ExpenseDecisionStatus.SUBMITTED.name,
                amountToman = entity.amountToman,
                updatedAt = now,
            )
        }
        caseId
    }

    override suspend fun decideExpense(
        caseId: Long,
        expenseId: Long,
        decision: SubmissionDecision,
        approvedAmountToman: Long?,
    ) = db.withTransaction {
        decideExpenseInTransaction(caseId, expenseId, decision, approvedAmountToman)
    }

    override suspend fun decideExpenses(
        decisions: List<ir.hoboho.shooting.domain.finance.ExpenseDecisionRequest>,
    ) = db.withTransaction {
        require(decisions.isNotEmpty()) { "At least one expense decision is required" }
        val keys = decisions.map { it.caseId to it.expenseId }
        require(keys.distinct().size == keys.size) { "An expense can only be decided once per batch" }
        decisions.forEach { request ->
            decideExpenseInTransaction(
                request.caseId,
                request.expenseId,
                request.decision,
                request.approvedAmountToman,
            )
        }
    }

    private suspend fun decideExpenseInTransaction(
        caseId: Long,
        expenseId: Long,
        decision: SubmissionDecision,
        approvedAmountToman: Long?,
    ) {
        val case = submissionDao.getCase(caseId) ?: throw NotFoundException("submission case $caseId")
        require(case.status == SubmissionCaseStatus.OPEN.name) { "Submission case is already closed" }
        require(submissionDao.getItems(caseId).any { it.expenseId == expenseId }) {
            "Expense is not part of this submission case"
        }
        val entity = expenseDao.getById(expenseId) ?: throw NotFoundException("expense $expenseId")
        val current = entity.toFinanceDomain()
        require(current.status == ExpenseDecisionStatus.SUBMITTED) {
            "Expense is not awaiting a company decision"
        }
        val updated = FinancialRules.applyDecision(current, decision, approvedAmountToman)
        val now = clock.nowEpochMilli()
        expenseDao.updateDecision(
            id = expenseId,
            status = updated.status.name,
            amountToman = updated.amountToman,
            updatedAt = now,
        )
        val attempt = submissionDao.getAttemptsForCase(caseId)
            .lastOrNull { it.expenseId == expenseId && it.decision == null }
            ?: throw IllegalStateException("No pending submission attempt for expense $expenseId")
        submissionDao.recordDecision(attempt.id, decision.name, now)

        val items = submissionDao.getItems(caseId)
        val allExpenses = expenseDao.getAllOldestFirst().map { it.toFinanceDomain() }
        val submission = ExpenseSubmissionCase(
            id = case.id,
            createdAtEpochMilli = case.createdAt,
            expenseIds = items.map { it.expenseId },
            status = SubmissionCaseStatus.valueOf(case.status),
        )
        val updatedCase = FinancialRules.updateCaseStatus(submission, allExpenses)
        if (updatedCase.status == SubmissionCaseStatus.CLOSED) {
            submissionDao.updateCaseStatus(caseId, SubmissionCaseStatus.CLOSED.name, now)
        }
    }

    override suspend fun getSubmissionHistory(expenseId: Long) =
        submissionDao.getAttemptsForExpense(expenseId).map { it.toFinanceDomain() }
}
