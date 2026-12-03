package ir.hoboho.shooting.feature.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ir.hoboho.shooting.core.common.StringProvider
import ir.hoboho.shooting.core.common.ValidationException
import ir.hoboho.shooting.domain.ExpenseCalculator
import ir.hoboho.shooting.domain.ExpenseOverview
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.CashLedgerEntry
import ir.hoboho.shooting.domain.repository.ExpenseRepository
import ir.hoboho.shooting.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ExpensesViewModel @Inject constructor(
    private val repository: ExpenseRepository,
    private val settingsRepository: SettingsRepository,
    private val strings: StringProvider,
) : ViewModel() {

    val expenses: StateFlow<List<Expense>> = repository.observeExpenses()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val cashLedger: StateFlow<List<CashLedgerEntry>> = repository.observeCashLedger()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val cashPosition = repository.observeCashPosition()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ir.hoboho.shooting.domain.model.CashPosition(0L))

    val companyPayments: StateFlow<List<CompanyPayment>> = repository.observeCompanyPayments()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val overview: StateFlow<ExpenseOverview> = combine(expenses, companyPayments) { rows, receipts ->
        ExpenseCalculator.overview(rows, receipts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ExpenseOverview())

    private val _paymentSaving = MutableStateFlow(false)
    val paymentSaving: StateFlow<Boolean> = _paymentSaving.asStateFlow()
    private val _paymentSaved = MutableStateFlow(false)
    val paymentSaved: StateFlow<Boolean> = _paymentSaved.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    fun recordCompanyPayment(amountText: String, dateEpochDay: Long, receiptReference: String) {
        if (_paymentSaving.value) return
        _paymentSaving.value = true
        viewModelScope.launch {
            try {
                val unit = settingsRepository.getSettings().currencyUnit
                val entered = NumberFormatter.parseToman(amountText)
                val amount = NumberFormatter.parseAmountToToman(amountText, unit)
                if (amount == null || amount <= 0L) {
                    _error.value = if (unit == ir.hoboho.shooting.domain.model.CurrencyUnit.RIAL && entered != null && entered % 10L != 0L)
                        "مبلغ ریالی باید مضرب ۱۰ باشد."
                    else strings.get(ir.hoboho.shooting.R.string.msg_expense_amount_required)
                    return@launch
                }
                repository.recordCompanyPayment(
                    amountToman = amount, dateEpochDay = dateEpochDay,
                    receiptReference = receiptReference.trim(),
                    note = strings.get(ir.hoboho.shooting.R.string.expense_company_payment_note),
                )
                _paymentSaved.value = true
            } catch (e: Exception) {
                _error.value = strings.get(ir.hoboho.shooting.R.string.error_generic)
            } finally {
                _paymentSaving.value = false
            }
        }
    }

    fun updateCompanyPayment(payment: CompanyPayment, amountText: String) {
        if (_paymentSaving.value) return
        _paymentSaving.value = true
        viewModelScope.launch {
            try {
                val unit = settingsRepository.getSettings().currencyUnit
                val entered = NumberFormatter.parseToman(amountText)
                val amount = NumberFormatter.parseAmountToToman(amountText, unit)
                if (amount == null || amount <= 0L) {
                    _error.value = if (unit == ir.hoboho.shooting.domain.model.CurrencyUnit.RIAL && entered != null && entered % 10L != 0L)
                        "مبلغ ریالی باید مضرب ۱۰ باشد."
                    else strings.validationMessage(ir.hoboho.shooting.domain.ValidationField.COMPANY_PAYMENT_AMOUNT)
                    return@launch
                }
                repository.updateCompanyPayment(payment.copy(amountToman = amount))
                _paymentSaved.value = true
            } catch (e: ValidationException) {
                _error.value = strings.validationMessage(e.issues.first().field)
            } catch (e: Exception) {
                _error.value = strings.get(ir.hoboho.shooting.R.string.error_generic)
            } finally {
                _paymentSaving.value = false
            }
        }
    }

    fun deleteCompanyPayment(id: Long) {
        if (_paymentSaving.value) return
        _paymentSaving.value = true
        viewModelScope.launch {
            try {
                repository.deleteCompanyPayment(id)
            } catch (e: Exception) {
                _error.value = strings.get(ir.hoboho.shooting.R.string.error_generic)
            } finally {
                _paymentSaving.value = false
            }
        }
    }

    fun delete(id: Long) = viewModelScope.launch {
        try {
            repository.delete(id)
        } catch (e: ValidationException) {
            _error.value = strings.validationMessage(e.issues.first().field)
        } catch (e: Exception) {
            _error.value = strings.get(ir.hoboho.shooting.R.string.error_generic)
        }
    }

    fun consumeError() { _error.value = null }
    fun consumePaymentSaved() { _paymentSaved.value = false }
}
