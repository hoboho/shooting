package ir.hoboho.shooting.data.mapper

import ir.hoboho.shooting.data.local.FinancialExpenseEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionCaseEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionAttemptEntity
import ir.hoboho.shooting.data.local.PettyCashReceiptEntity
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionAttempt
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision

fun PettyCashReceiptEntity.toFinanceDomain() = PettyCashReceipt(
    id = id,
    dateEpochDay = dateEpochDay,
    amountToman = amountToman,
    description = description,
    uuid = uuid,
    createdAtEpochMilli = createdAt,
    updatedAtEpochMilli = updatedAt,
)

fun FinancialExpenseEntity.toFinanceDomain() = FinancialExpense(
    id = id,
    dateEpochDay = dateEpochDay,
    amountToman = amountToman,
    description = description,
    invoiceNumber = invoiceNumber,
    status = runCatching { ExpenseDecisionStatus.valueOf(status) }
        .getOrDefault(ExpenseDecisionStatus.READY_TO_SUBMIT),
    uuid = uuid,
    createdAtEpochMilli = createdAt,
    updatedAtEpochMilli = updatedAt,
)

fun ExpenseSubmissionCaseEntity.toFinanceDomain(expenseIds: List<Long>) = ExpenseSubmissionCase(
    id = id,
    createdAtEpochMilli = createdAt,
    expenseIds = expenseIds,
    status = runCatching { SubmissionCaseStatus.valueOf(status) }
        .getOrDefault(SubmissionCaseStatus.OPEN),
    uuid = uuid,
    closedAtEpochMilli = closedAt,
)

fun ExpenseSubmissionAttemptEntity.toFinanceDomain() = ExpenseSubmissionAttempt(
    id = id,
    caseId = caseId,
    expenseId = expenseId,
    submittedAtEpochMilli = submittedAt,
    decidedAtEpochMilli = decidedAt,
    decision = decision?.let { runCatching { SubmissionDecision.valueOf(it) }.getOrNull() },
    uuid = uuid,
)
