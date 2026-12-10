package ir.hoboho.shooting.feature.reports

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ir.hoboho.shooting.R
import ir.hoboho.shooting.core.common.StringProvider
import ir.hoboho.shooting.core.date.DateRange
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.share.PublicDownloadSaver
import ir.hoboho.shooting.core.share.FileSharer
import ir.hoboho.shooting.core.share.ReportFileWriter
import ir.hoboho.shooting.domain.PeriodAggregator
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.PeriodReport
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.FinancialPosition
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.repository.FinancialRepository
import ir.hoboho.shooting.core.report.TenkhahExcelExporter
import java.io.File
import ir.hoboho.shooting.domain.report.ExpenseReportRow
import ir.hoboho.shooting.domain.report.ReportSpecBuilder
import ir.hoboho.shooting.domain.report.ExpensePdfScope
import ir.hoboho.shooting.domain.report.ReportFileNames
import ir.hoboho.shooting.domain.repository.ExpenseRepository
import ir.hoboho.shooting.domain.repository.ProjectRepository
import ir.hoboho.shooting.domain.repository.ReferenceRepository
import ir.hoboho.shooting.domain.repository.WorkdayRepository
import ir.hoboho.shooting.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class ReportTab { DAILY, PERIOD, PROJECT, EXPENSES }

data class ReportsUiState(
    val tab: ReportTab = ReportTab.DAILY,
    val range: DateRange = DateRange.thisMonth(),
    val projectFilter: Long? = null,
    val projects: List<Project> = emptyList(),
    val workdays: List<Workday> = emptyList(),
    val selectedWorkdayId: Long? = null,
    val cableTypes: List<CableType> = emptyList(),
    val periodReport: PeriodReport = PeriodReport(
        range = DateRange.thisMonth(), projectFilter = null, projectFilterName = null,
        workdayCount = 0, totalLengthMeters = 0, dailyBreakdown = emptyList(),
        projectBreakdown = emptyList(), expenseCount = 0, totalExpensesToman = 0L,
        receivedToman = 0L, outstandingToman = 0L,
    ),
    val expenseRows: List<ExpenseReportRow> = emptyList(),
    val companyPayments: List<CompanyPayment> = emptyList(),
    val pettyCashReceipts: List<PettyCashReceipt> = emptyList(),
    val financialExpenses: List<FinancialExpense> = emptyList(),
    val allFinancialExpenses: List<FinancialExpense> = emptyList(),
    val submissionCases: List<ExpenseSubmissionCase> = emptyList(),
    val financialPosition: FinancialPosition = FinancialPosition(0L, 0L),
    val message: String? = null,
)

@HiltViewModel
class ReportsViewModel @Inject constructor(
    private val workdayRepository: WorkdayRepository,
    private val expenseRepository: ExpenseRepository,
    private val financialRepository: FinancialRepository,
    private val projectRepository: ProjectRepository,
    private val referenceRepository: ReferenceRepository,
    private val settingsRepository: SettingsRepository,
    private val writer: ReportFileWriter,
    private val saver: PublicDownloadSaver,
    private val sharer: FileSharer,
    private val strings: StringProvider,
    @ApplicationContext private val appContext: Context,
) : ViewModel() {

    val cashLedger = expenseRepository.observeCashLedger()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val tab = MutableStateFlow(ReportTab.DAILY)
    private val range = MutableStateFlow(DateRange.thisMonth())
    private val projectFilter = MutableStateFlow<Long?>(null)
    private val selectedWorkdayId = MutableStateFlow<Long?>(null)
    private val _state = MutableStateFlow(ReportsUiState())
    private val _pdfReady = MutableStateFlow(false)
    private val _excelFile = MutableStateFlow<File?>(null)
    val excelFile: StateFlow<File?> = _excelFile.asStateFlow()
    val pdfReady: StateFlow<Boolean> = _pdfReady.asStateFlow()
    private var generatedPdf: File? = null
    val state: StateFlow<ReportsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            combine(
                projectRepository.observeProjects(),
                workdayRepository.observeWorkdaysWithOperations(),
                expenseRepository.observeExpenses(),
                combine(
                    expenseRepository.observeCompanyPayments(),
                    financialRepository.observeReceipts(),
                    combine(
                        financialRepository.observeExpenses(),
                        financialRepository.observeSubmissionCases(),
                    ) { financialExpenses, submissionCases -> financialExpenses to submissionCases },
                    financialRepository.observePosition(),
                    combine(
                        tab,
                        range,
                        projectFilter,
                        selectedWorkdayId,
                        referenceRepository.observeCableTypes(),
                    ) { t, r, p, s, cables -> ReportsInputs(t, r, p, s, cables) },
                ) { companyPayments, receipts, expenseData, position, inputs ->
                    inputs.copy(
                        companyPayments = companyPayments,
                        pettyCashReceipts = receipts,
                        financialExpenses = expenseData.first,
                        submissionCases = expenseData.second,
                        financialPosition = position,
                    )
                },
            ) { projects, workdays, expenses, inputs ->
                val filteredWorkdays = PeriodAggregator.filterWorkdays(workdays, inputs.range, inputs.projectId)
                val filteredExpenses = PeriodAggregator.filterExpenses(expenses, inputs.range, inputs.projectId)
                val projectName = inputs.projectId?.let { id -> projects.firstOrNull { it.id == id }?.name }
                val chosenId = selectVisibleWorkday(inputs.selectedId, filteredWorkdays.map { it.id })
                ReportsUiState(
                    tab = inputs.tab,
                    range = inputs.range,
                    projectFilter = inputs.projectId,
                    projects = projects,
                    workdays = filteredWorkdays,
                    selectedWorkdayId = chosenId,
                    cableTypes = inputs.cableTypes,
                    periodReport = PeriodAggregator.build(
                        range = inputs.range,
                        projectFilter = inputs.projectId,
                        projectFilterName = projectName,
                        workdays = workdays,
                        expenses = expenses.filter { it.companyApproved },
                        companyPayments = inputs.companyPayments,
                        cableTypes = inputs.cableTypes,
                    ),
                    expenseRows = filteredExpenses.filter { it.companyApproved }.map { expense ->
                        ExpenseReportRow(
                            expense,
                            filteredWorkdays.firstOrNull { it.id == expense.workdayId }?.workArea.orEmpty(),
                        )
                    },
                    companyPayments = inputs.companyPayments.filter { it.dateEpochDay in inputs.range.startEpochDay..inputs.range.endEpochDay },
                    pettyCashReceipts = inputs.pettyCashReceipts.filter { it.dateEpochDay in inputs.range.startEpochDay..inputs.range.endEpochDay },
                    financialExpenses = inputs.financialExpenses.filter { it.dateEpochDay in inputs.range.startEpochDay..inputs.range.endEpochDay },
                    allFinancialExpenses = inputs.financialExpenses,
                    submissionCases = inputs.submissionCases,
                    financialPosition = inputs.financialPosition,
                )
            }.collect { combined ->
                _state.value = combined.copy(message = _state.value.message)
                if (selectedWorkdayId.value != combined.selectedWorkdayId) {
                    selectedWorkdayId.value = combined.selectedWorkdayId
                }
            }
        }
    }

    fun setTab(value: ReportTab) { tab.value = value }
    fun setRange(start: Long, end: Long) {
        if (end < start) {
            showMessage(strings.get(R.string.msg_invalid_range))
            return
        }
        range.value = DateRange(start, end)
    }
    fun setProjectFilter(id: Long?) { projectFilter.value = id }
    fun setSelectedWorkday(id: Long) { selectedWorkdayId.value = id }

    fun exportDailyPdf() {
        val id = _state.value.selectedWorkdayId?.takeIf { id -> _state.value.workdays.any { it.id == id } } ?: run {
            showMessage(strings.get(R.string.msg_no_data_for_pdf)); return
        }
        viewModelScope.launch {
            try {
                val workday = workdayRepository.getWorkday(id)
                    ?: throw IllegalStateException("missing workday")
                val cables = referenceRepository.getAllCableTypes()
                val spec = ReportSpecBuilder.daily(workday, cables, settingsRepository.getSettings().operatorName)
                val name = "daily-${DateFormatter.format(workday.dateEpochDay, false).replace('/', '-')}-${workday.id}.pdf"
                val file = withContext(Dispatchers.IO) { writer.writePdf(spec, name) }
                val saved = persistPdf(file, name)
                generatedPdf = file
                _pdfReady.value = true
                showMessage(pdfSavedMessage(saved))
            } catch (t: Throwable) {
                showMessage(strings.get(R.string.msg_pdf_failed))
            }
        }
    }

    fun exportPeriodPdf() {
        val report = _state.value.periodReport
        if (report.workdayCount == 0 && report.expenseCount == 0) {
            showMessage(strings.get(R.string.msg_no_data_for_pdf)); return
        }
        viewModelScope.launch {
            try {
                val settings = settingsRepository.getSettings()
                val spec = ReportSpecBuilder.period(report, settings.operatorName, settings.currencyUnit)
                val name = "period-${DateFormatter.format(report.range.startEpochDay, false).replace('/', '-')}.pdf"
                val file = withContext(Dispatchers.IO) { writer.writePdf(spec, name) }
                val saved = persistPdf(file, name)
                generatedPdf = file
                _pdfReady.value = true
                showMessage(pdfSavedMessage(saved))
            } catch (t: Throwable) {
                showMessage(strings.get(R.string.msg_pdf_failed))
            }
        }
    }

    fun exportProjectPdf() {
        val current = _state.value
        val projectId = current.projectFilter
        val project = current.projects.firstOrNull { it.id == projectId }
        if (project == null || current.workdays.isEmpty()) {
            showMessage(strings.get(R.string.msg_no_data_for_pdf)); return
        }
        viewModelScope.launch {
            try {
                val spec = ReportSpecBuilder.projectOperations(current.workdays, project, current.cableTypes, current.range, settingsRepository.getSettings().operatorName)
                val name = ReportFileNames.project(project.id, current.range)
                val file = withContext(Dispatchers.IO) { writer.writePdf(spec, name) }
                val saved = persistPdf(file, name)
                generatedPdf = file
                _pdfReady.value = true
                showMessage(pdfSavedMessage(saved))
            } catch (t: Throwable) {
                showMessage(strings.get(R.string.msg_pdf_failed))
            }
        }
    }

    fun exportExpensesPdf(scope: ExpensePdfScope = ExpensePdfScope.ALL) {
        val current = _state.value
        val visibleExpenses = when (scope) {
            ExpensePdfScope.ALL -> current.financialExpenses
            ExpensePdfScope.READY_TO_SUBMIT -> current.financialExpenses.filter {
                it.status == ExpenseDecisionStatus.READY_TO_SUBMIT
            }
            ExpensePdfScope.SENT -> current.financialExpenses.filter {
                it.status != ExpenseDecisionStatus.READY_TO_SUBMIT
            }
        }
        if (visibleExpenses.isEmpty()) {
            showMessage(strings.get(R.string.msg_no_data_for_pdf)); return
        }
        viewModelScope.launch {
            try {
                val settings = settingsRepository.getSettings()
                val spec = ReportSpecBuilder.financialExpenses(
                    current.financialExpenses,
                    current.range,
                    current.companyPayments,
                    settings.operatorName,
                    settings.currencyUnit,
                    scope,
                )
                val suffix = when (scope) {
                    ExpensePdfScope.ALL -> "all"
                    ExpensePdfScope.READY_TO_SUBMIT -> "ready"
                    ExpensePdfScope.SENT -> "sent"
                }
                val name = "expenses-$suffix-${DateFormatter.format(current.range.startEpochDay, false).replace('/', '-')}.pdf"
                val file = withContext(Dispatchers.IO) { writer.writePdf(spec, name) }
                val saved = persistPdf(file, name)
                generatedPdf = file
                _pdfReady.value = true
                showMessage(pdfSavedMessage(saved))
            } catch (t: Throwable) {
                showMessage(strings.get(R.string.msg_pdf_failed))
            }
        }
    }

    fun exportExpensesSummaryPdf() {
        val current = _state.value
        if (current.expenseRows.isEmpty() && current.companyPayments.isEmpty()) {
            showMessage(strings.get(R.string.msg_no_data_for_pdf)); return
        }
        viewModelScope.launch {
            try {
                val settings = settingsRepository.getSettings()
                val spec = ReportSpecBuilder.expensesExecutiveSummary(
                    current.expenseRows, current.companyPayments, current.range,
                    current.projectFilter != null, cashLedger.value,
                    settings.operatorName, settings.currencyUnit,
                )
                val name = "financial-summary-${DateFormatter.format(current.range.startEpochDay, false).replace('/', '-')}.pdf"
                val file = withContext(Dispatchers.IO) { writer.writePdf(spec, name) }
                val saved = persistPdf(file, name)
                generatedPdf = file
                _pdfReady.value = true
                showMessage(pdfSavedMessage(saved))
            } catch (t: Throwable) {
                showMessage(strings.get(R.string.msg_pdf_failed))
            }
        }
    }

    fun exportExpensesExcel(caseId: Long) {
        val current = _state.value
        val submissionCase = current.submissionCases.firstOrNull { it.id == caseId }
        if (submissionCase == null) {
            showMessage("پرونده ارسال انتخاب‌شده پیدا نشد.")
            return
        }
        val expensesById = current.allFinancialExpenses.associateBy { it.id }
        val expenses = submissionCase.expenseIds.mapNotNull(expensesById::get)
        if (expenses.isEmpty() || expenses.size != submissionCase.expenseIds.distinct().size) {
            showMessage("فاکتورهای این پرونده برای خروجی اکسل کامل نیستند.")
            return
        }
        viewModelScope.launch {
            try {
                val name = "tankhah-no${caseId}.xlsx"
                val file = withContext(Dispatchers.IO) {
                    File(appContext.cacheDir, name).also { TenkhahExcelExporter.write(it, expenses, caseId) }
                }
                _excelFile.value = file
            } catch (t: Throwable) {
                showMessage("ساخت فایل اکسل ناموفق بود.")
            }
        }
    }

    fun consumeExcelFile() { _excelFile.value = null }

    fun openGeneratedPdf() { generatedPdf?.let { runCatching { sharer.openPdf(it) } } }

    fun consumeMessage() { _state.value = _state.value.copy(message = null) }

    private suspend fun persistPdf(file: File, name: String): PublicDownloadSaver.SavedFile? =
        withContext(Dispatchers.IO) {
            runCatching { saver.savePdf(file, name) }.getOrNull()
        }

    private fun pdfSavedMessage(saved: PublicDownloadSaver.SavedFile?): String =
        saved?.let { strings.get(R.string.msg_pdf_saved, it.displayPath) }
            ?: strings.get(R.string.msg_save_failed)

    private fun showMessage(text: String) { _state.value = _state.value.copy(message = text) }

    private data class ReportsInputs(
        val tab: ReportTab,
        val range: DateRange,
        val projectId: Long?,
        val selectedId: Long?,
        val cableTypes: List<CableType>,
        val companyPayments: List<CompanyPayment> = emptyList(),
        val pettyCashReceipts: List<PettyCashReceipt> = emptyList(),
        val financialExpenses: List<FinancialExpense> = emptyList(),
        val submissionCases: List<ExpenseSubmissionCase> = emptyList(),
        val financialPosition: FinancialPosition = FinancialPosition(0L, 0L),
    )
}
