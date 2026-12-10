package ir.hoboho.shooting.feature.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ir.hoboho.shooting.core.common.StringProvider
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.ExpenseDecisionRequest
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.FinancialPosition
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.domain.repository.FinancialRepository
import ir.hoboho.shooting.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FinancialUiState(
    val receipts: List<PettyCashReceipt> = emptyList(),
    val expenses: List<FinancialExpense> = emptyList(),
    val submissionCases: List<ExpenseSubmissionCase> = emptyList(),
    val position: FinancialPosition = FinancialPosition(0L, 0L),
    val currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
    val saving: Boolean = false,
    val message: String? = null,
    val actionSucceeded: Boolean = false,
)

@HiltViewModel
class FinancialViewModel @Inject constructor(
    private val repository: FinancialRepository,
    private val settingsRepository: SettingsRepository,
    private val strings: StringProvider,
) : ViewModel() {

    private val _state = MutableStateFlow(FinancialUiState())
    val state: StateFlow<FinancialUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.observeReceipts(),
                repository.observeExpenses(),
                repository.observeSubmissionCases(),
                repository.observePosition(),
                settingsRepository.observeSettings(),
            ) { receipts, expenses, cases, position, settings ->
                FinancialUiState(
                    receipts = receipts,
                    expenses = expenses,
                    submissionCases = cases,
                    position = position,
                    currencyUnit = settings.currencyUnit,
                    saving = _state.value.saving,
                    message = _state.value.message,
                    actionSucceeded = _state.value.actionSucceeded,
                )
            }.collect { _state.value = it }
        }
    }

    fun saveReceipt(id: Long, dateEpochDay: Long, amountText: String, description: String) =
        runFinancialAction {
            val amount = parseAmount(amountText)
            repository.saveReceipt(PettyCashReceipt(id, dateEpochDay, amount, description))
            "تنخواه دریافتی ذخیره شد."
        }

    fun saveExpense(id: Long, dateEpochDay: Long, amountText: String, description: String, invoiceNumber: String) =
        runFinancialAction {
            val amount = parseAmount(amountText)
            val existing = _state.value.expenses.firstOrNull { it.id == id }
            repository.saveExpense(
                FinancialExpense(
                    id = id,
                    dateEpochDay = dateEpochDay,
                    amountToman = amount,
                    description = description,
                    invoiceNumber = invoiceNumber,
                    status = existing?.status ?: ExpenseDecisionStatus.READY_TO_SUBMIT,
                ),
            )
            "هزینه ذخیره شد."
        }

    fun deleteReceipt(id: Long) = runFinancialAction {
        repository.deleteReceipt(id)
        "تنخواه دریافتی حذف شد."
    }

    fun deleteExpense(id: Long) = runFinancialAction {
        repository.deleteExpense(id)
        "هزینه حذف شد."
    }

    fun submitExpenses(expenseIds: List<Long>) = runFinancialAction {
        val caseId = repository.submitExpenses(expenseIds)
        "پرونده ارسال شماره $caseId ایجاد شد."
    }

    fun decideExpense(
        caseId: Long,
        expenseId: Long,
        decision: SubmissionDecision,
        approvedAmountText: String = "",
    ) = runFinancialAction {
        val approvedAmount = if (approvedAmountText.isBlank()) null else parseAmount(approvedAmountText)
        repository.decideExpense(caseId, expenseId, decision, approvedAmount)
        if (decision == SubmissionDecision.APPROVED) "تأیید هزینه ثبت شد." else "رد هزینه ثبت شد."
    }

    fun decideExpenses(expenseIds: List<Long>, decision: SubmissionDecision) = runFinancialAction {
        require(expenseIds.isNotEmpty()) { "حداقل یک فاکتور را انتخاب کنید." }
        val uniqueIds = expenseIds.distinct()
        val current = _state.value
        val requests = uniqueIds.map { expenseId ->
            val matchingCases = current.submissionCases.filter { submission ->
                submission.status == ir.hoboho.shooting.domain.finance.SubmissionCaseStatus.OPEN &&
                    expenseId in submission.expenseIds
            }
            require(matchingCases.size == 1) { "پرونده فعال فاکتور $expenseId پیدا نشد." }
            val expense = current.expenses.firstOrNull { it.id == expenseId }
            require(expense?.status == ExpenseDecisionStatus.SUBMITTED) {
                "فاکتور $expenseId دیگر در انتظار تأیید نیست."
            }
            ExpenseDecisionRequest(
                caseId = matchingCases.single().id,
                expenseId = expenseId,
                decision = decision,
            )
        }
        repository.decideExpenses(requests)
        if (decision == SubmissionDecision.APPROVED) {
            "تعداد ${uniqueIds.size} فاکتور با موفقیت تأیید شد."
        } else {
            "تعداد ${uniqueIds.size} فاکتور رد شد."
        }
    }

    fun consumeMessage() = _state.update { it.copy(message = null, actionSucceeded = false) }

    private suspend fun parseAmount(value: String): Long {
        val unit = settingsRepository.getSettings().currencyUnit
        val parsed = NumberFormatter.parseAmountToToman(value, unit)
            ?: throw IllegalArgumentException(strings.get(ir.hoboho.shooting.R.string.msg_expense_amount_required))
        if (parsed <= 0L) throw IllegalArgumentException(strings.get(ir.hoboho.shooting.R.string.msg_expense_amount_required))
        val entered = NumberFormatter.parseToman(value)
        if (unit == CurrencyUnit.RIAL && entered != null && entered % 10L != 0L) {
            throw IllegalArgumentException("مبلغ ریالی باید مضرب ۱۰ باشد.")
        }
        return parsed
    }

    private fun runFinancialAction(action: suspend () -> String) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, message = null) }
        viewModelScope.launch {
            try {
                val message = action()
                _state.update { it.copy(saving = false, message = message, actionSucceeded = true) }
            } catch (error: Exception) {
                _state.update {
                    it.copy(
                        saving = false,
                        message = error.message?.takeIf { it.isNotBlank() }
                            ?: strings.get(ir.hoboho.shooting.R.string.error_generic),
                    )
                }
            }
        }
    }
}
