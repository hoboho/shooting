package ir.hoboho.shooting.data.repository

import ir.hoboho.shooting.domain.model.CashLedgerEntry
import ir.hoboho.shooting.domain.model.CashPosition
import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.repository.ExpenseRepository
import ir.hoboho.shooting.domain.repository.FinancialRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Compatibility adapter for the existing dashboard/report APIs.
 * All values are read from the normalized finance repository; the legacy
 * expense/category/payment tables are no longer written by this adapter.
 */
@Singleton
class ExpenseRepositoryImpl @Inject constructor(
    private val financialRepository: FinancialRepository,
) : ExpenseRepository {

    override fun observeExpenses(): Flow<List<Expense>> =
        financialRepository.observeExpenses().map { rows -> rows.map(FinancialExpense::toLegacyExpense) }

    override fun observeExpensesInRange(start: Long, end: Long): Flow<List<Expense>> =
        observeExpenses().map { rows -> rows.filter { it.dateEpochDay in start..end } }

    override fun observeExpense(id: Long): Flow<Expense?> =
        observeExpenses().map { rows -> rows.firstOrNull { it.id == id } }

    override suspend fun getExpense(id: Long): Expense? =
        financialRepository.observeExpenses().map { rows -> rows.firstOrNull { it.id == id } }
            .let { flow -> kotlinx.coroutines.flow.first(flow) }
            ?.toLegacyExpense()

    override suspend fun getAllExpenses(): List<Expense> =
        kotlinx.coroutines.flow.first(financialRepository.observeExpenses()).map(FinancialExpense::toLegacyExpense)

    override suspend fun save(expense: Expense): Long =
        financialRepository.saveExpense(
            FinancialExpense(
                id = expense.id,
                dateEpochDay = expense.dateEpochDay,
                amountToman = expense.amountToman,
                description = expense.description,
                status = if (expense.companyApproved) ExpenseDecisionStatus.APPROVED
                    else ExpenseDecisionStatus.READY_TO_SUBMIT,
            ),
        )

    override suspend fun delete(id: Long) = financialRepository.deleteExpense(id)

    override fun observeCashLedger(): Flow<List<CashLedgerEntry>> =
        combine(
            financialRepository.observeReceipts(),
            financialRepository.observeExpenses(),
        ) { receipts, expenses ->
            buildList {
                receipts.forEach { receipt ->
                    add(
                        CashLedgerEntry(
                            id = receipt.id,
                            uuid = "receipt-${receipt.id}",
                            idempotencyKey = "receipt:${receipt.id}",
                            originType = "RECEIPT",
                            originId = receipt.id,
                            amountToman = receipt.amountToman,
                            dateEpochDay = receipt.dateEpochDay,
                            description = receipt.description,
                            createdAt = 0L,
                        ),
                    )
                }
                expenses.filter { it.status == ExpenseDecisionStatus.APPROVED }.forEach { expense ->
                    add(
                        CashLedgerEntry(
                            id = -expense.id,
                            uuid = "expense-${expense.id}",
                            idempotencyKey = "expense:${expense.id}",
                            originType = "EXPENSE",
                            originId = expense.id,
                            amountToman = -expense.amountToman,
                            dateEpochDay = expense.dateEpochDay,
                            description = expense.description,
                            createdAt = 0L,
                        ),
                    )
                }
            }.sortedWith(compareBy<CashLedgerEntry> { it.dateEpochDay }.thenBy { it.id })
        }

    override fun observeCashPosition(): Flow<CashPosition> =
        financialRepository.observePosition().map { CashPosition(it.cashboxBalanceToman) }

    override fun observeCompanyPayments(): Flow<List<CompanyPayment>> =
        financialRepository.observeReceipts().map { rows -> rows.map(PettyCashReceipt::toLegacyPayment) }

    override suspend fun getAllCompanyPayments(): List<CompanyPayment> =
        kotlinx.coroutines.flow.first(financialRepository.observeReceipts()).map(PettyCashReceipt::toLegacyPayment)

    override suspend fun recordCompanyPayment(
        amountToman: Long,
        dateEpochDay: Long,
        receiptReference: String,
        note: String,
    ): Long = financialRepository.saveReceipt(
        PettyCashReceipt(
            id = 0L,
            dateEpochDay = dateEpochDay,
            amountToman = amountToman,
            description = receiptReference.ifBlank { note },
        ),
    )

    override suspend fun updateCompanyPayment(payment: CompanyPayment) {
        val existing = getAllCompanyPayments().firstOrNull { it.id == payment.id }
            ?: throw IllegalArgumentException("Unknown petty-cash receipt: ${payment.id}")
        financialRepository.saveReceipt(
            PettyCashReceipt(
                id = existing.id,
                dateEpochDay = payment.dateEpochDay,
                amountToman = payment.amountToman,
                description = payment.receiptReference.ifBlank { payment.note },
            ),
        )
    }

    override suspend fun deleteCompanyPayment(id: Long) = financialRepository.deleteReceipt(id)

    private fun FinancialExpense.toLegacyExpense() = Expense(
        id = id,
        uuid = "finance-expense-$id",
        dateEpochDay = dateEpochDay,
        categoryId = 0L,
        categoryName = "",
        amountToman = amountToman,
        description = description,
        companyApproved = status == ExpenseDecisionStatus.APPROVED,
    )

    private fun PettyCashReceipt.toLegacyPayment() = CompanyPayment(
        id = id,
        uuid = "finance-receipt-$id",
        amountToman = amountToman,
        dateEpochDay = dateEpochDay,
        receiptReference = description,
        note = description,
    )
}
