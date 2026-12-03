package ir.hoboho.shooting.feature.expenses

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ir.hoboho.shooting.core.common.StringProvider
import ir.hoboho.shooting.core.common.ValidationException
import ir.hoboho.shooting.core.date.JalaliCalendar
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.Validator
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.ExpenseCategory
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.domain.repository.SettingsRepository
import ir.hoboho.shooting.domain.repository.ExpenseRepository
import ir.hoboho.shooting.domain.repository.ProjectRepository
import ir.hoboho.shooting.domain.repository.ReferenceRepository
import ir.hoboho.shooting.domain.repository.WorkdayRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ExpenseEditorState(
    val id: Long = 0L,
    val uuid: String = "",
    val createdAt: Long = 0L,
    val dateEpochDay: Long = JalaliCalendar.todayEpochDay(),
    val categoryId: Long? = null,
    val amount: String = "",
    val currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
    val amountConversionInvalid: Boolean = false,
    val saving: Boolean = false,
    val description: String = "",
    val receiptReference: String = "",
    val companyApproved: Boolean = true,
    val projectId: Long? = null,
    val workdayId: Long? = null,
    val categories: List<ExpenseCategory> = emptyList(),
    val projects: List<Project> = emptyList(),
    val workdays: List<Workday> = emptyList(),
    val amountToman: Long = 0L,
    val saved: Boolean = false,
    val deleted: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class ExpenseEditorViewModel @Inject constructor(
    private val expenseRepository: ExpenseRepository,
    private val projectRepository: ProjectRepository,
    private val workdayRepository: WorkdayRepository,
    private val referenceRepository: ReferenceRepository,
    private val settingsRepository: SettingsRepository,
    private val strings: StringProvider,
) : ViewModel() {

    private val _state = MutableStateFlow(ExpenseEditorState())
    val state: StateFlow<ExpenseEditorState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            settingsRepository.observeSettings().collect { settings -> setCurrencyUnit(settings.currencyUnit) }
        }
        viewModelScope.launch {
            combine(
                referenceRepository.observeActiveCategories(),
                projectRepository.observeActiveProjects(),
                workdayRepository.observeWorkdays(),
            ) { categories, projects, workdays -> Triple(categories, projects, workdays) }
                .collect { (categories, projects, workdays) ->
                    _state.update { state ->
                        state.copy(
                            categories = categories,
                            projects = projects,
                            workdays = workdays,
                            categoryId = state.categoryId ?: categories.firstOrNull()?.id,
                        )
                    }
                }
        }
    }

    fun load(expenseId: Long) {
        if (expenseId <= 0L) return
        viewModelScope.launch {
            val expense = expenseRepository.getExpense(expenseId) ?: return@launch
            val currencyUnit = settingsRepository.getSettings().currencyUnit
            _state.update {
                it.copy(
                    id = expense.id, uuid = expense.uuid, createdAt = expense.createdAt,
                    dateEpochDay = expense.dateEpochDay, categoryId = expense.categoryId,
                    currencyUnit = currencyUnit,
                    amount = NumberFormatter.amountInputValue(expense.amountToman, currencyUnit).orEmpty(),
                    description = expense.description,
                    receiptReference = expense.receiptReference,
                    companyApproved = expense.companyApproved,
                    projectId = expense.projectId, workdayId = expense.workdayId,
                    amountToman = expense.amountToman,
                )
            }
        }
    }

    fun setCurrencyUnit(unit: CurrencyUnit) {
        _state.update { current ->
            if (current.currencyUnit == unit) current
            else {
                val amount = if (current.amountConversionInvalid) null
                    else NumberFormatter.convertAmountInput(current.amount, current.currencyUnit, unit)
                current.copy(
                    currencyUnit = unit,
                    amount = amount ?: current.amount,
                    amountConversionInvalid = current.amountConversionInvalid || (amount == null && current.amount.isNotBlank()),
                    error = if (amount == null) "تبدیل مبلغ دقیق نبود؛ مبلغ این فیلد را دوباره وارد کنید." else current.error,
                )
            }
        }
    }

    fun setDate(value: Long) = _state.update { it.copy(dateEpochDay = value) }
    fun setCategory(value: Long) = _state.update { it.copy(categoryId = value, error = null) }
    fun setAmount(value: String) = _state.update { it.copy(amount = value, amountConversionInvalid = false, error = null) }
    fun setDescription(value: String) = _state.update { it.copy(description = value) }
    fun setReceipt(value: String) = _state.update { it.copy(receiptReference = value) }
    fun setCompanyApproved(value: Boolean) = _state.update { it.copy(companyApproved = value, error = null) }
    fun setProject(value: Long?) = _state.update { it.copy(projectId = value) }
    fun setWorkday(value: Long?) = _state.update { it.copy(workdayId = value) }

    fun save() {
        val current = _state.value
        if (current.saving || current.saved) return
        if (current.amountConversionInvalid) {
            _state.update { it.copy(error = "مبلغ هزینه را با واحد پول جدید دوباره وارد کنید.") }
            return
        }
        val enteredAmount = NumberFormatter.parseToman(current.amount)
        if (current.currencyUnit == CurrencyUnit.RIAL && enteredAmount != null && enteredAmount % 10L != 0L) {
            _state.update { it.copy(error = "مبلغ ریالی باید مضرب ۱۰ باشد.") }
            return
        }
        val amount = NumberFormatter.parseAmountToToman(current.amount, current.currencyUnit)
        val issues = Validator.expense(amount, current.categoryId, current.amount)
        if (issues.isNotEmpty()) {
            _state.update { it.copy(error = strings.validationMessage(issues.first().field)) }
            return
        }
        _state.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val id = expenseRepository.save(
                    Expense(
                        id = current.id, uuid = current.uuid, dateEpochDay = current.dateEpochDay,
                        categoryId = current.categoryId!!, amountToman = amount!!,
                        description = current.description.trim(),
                        receiptReference = current.receiptReference.trim(),
                        companyApproved = current.companyApproved,
                        projectId = current.projectId, workdayId = current.workdayId,
                        createdAt = current.createdAt,
                    ),
                )
                _state.update {
                    it.copy(id = id, amountToman = amount, saved = true, saving = false)
                }
            } catch (e: ValidationException) {
                _state.update { it.copy(error = strings.validationMessage(e.issues.first().field), saving = false) }
            } catch (e: Exception) {
                _state.update { it.copy(error = strings.get(ir.hoboho.shooting.R.string.error_generic), saving = false) }
            }
        }
    }

    fun consumeSaved() = _state.update { it.copy(saved = false) }

    fun delete() {
        val id = _state.value.id
        if (id == 0L) return
        viewModelScope.launch {
            try {
                expenseRepository.delete(id)
                _state.update { it.copy(deleted = true) }
            } catch (e: ValidationException) {
                _state.update { it.copy(error = strings.validationMessage(e.issues.first().field)) }
            }
        }
    }
}
