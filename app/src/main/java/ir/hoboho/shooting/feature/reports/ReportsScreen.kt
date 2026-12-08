@file:OptIn(ExperimentalMaterial3Api::class)

package ir.hoboho.shooting.feature.reports

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.hoboho.shooting.R
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.core.format.LocalCurrencyUnit
import ir.hoboho.shooting.domain.PeriodAggregator
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.model.CableLengthRow
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.report.ExpensePdfScope
import ir.hoboho.shooting.ui.components.ChoiceChips
import ir.hoboho.shooting.ui.components.DateRangeFields
import ir.hoboho.shooting.ui.components.EmptyState
import ir.hoboho.shooting.ui.components.SectionCard
import ir.hoboho.shooting.ui.components.ShootingButton
import ir.hoboho.shooting.ui.components.ShootingDropdown
import ir.hoboho.shooting.ui.components.ShootingSearchableDropdown
import ir.hoboho.shooting.ui.components.StatRow
import ir.hoboho.shooting.ui.components.rememberFileSaveAction

private fun workdayLabel(workday: Workday): String =
    "${workday.projectName} — ${DateFormatter.format(workday.dateEpochDay)}"

@Composable
private fun CableBreakdownRows(rows: List<CableLengthRow>) {
    if (rows.isEmpty()) {
        EmptyState(stringResource(R.string.label_no_data))
        return
    }
    rows.forEach { row ->
        StatRow(
            label = row.label,
            value = NumberFormatter.formatMeters(row.totalLengthMeters),
            hint = "${stringResource(R.string.settings_core_count)}: ${NumberFormatter.formatInteger(row.coreCount)}" +
                " | ${stringResource(R.string.label_operation_count)}: ${NumberFormatter.formatInteger(row.operationCount)}",
        )
    }
}

/** Keeps the "all projects" option as a real, labelled, non-null selection. */
private data class ProjectFilterChoice(val project: Project?)

@Composable
fun ReportsScreen(viewModel: ReportsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currencyUnit = LocalCurrencyUnit.current
    val pdfReady by viewModel.pdfReady.collectAsStateWithLifecycle()
    val excelFile by viewModel.excelFile.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedSubmissionCaseId by remember { mutableStateOf<Long?>(null) }
    var selectedExpensePdfScope by remember { mutableStateOf(ExpensePdfScope.ALL) }
    val excelSaveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    ) { uri ->
        val source = excelFile
        if (uri != null && source != null) {
            runCatching {
                val output = context.contentResolver.openOutputStream(uri)
                    ?: error("Unable to open destination")
                source.inputStream().use { input -> output.use { input.copyTo(it) } }
            }.onSuccess {
                scope.launch { snackbar.showSnackbar("فایل اکسل ذخیره شد.") }
            }.onFailure {
                scope.launch { snackbar.showSnackbar("ذخیره فایل اکسل ناموفق بود.") }
            }
        }
        viewModel.consumeExcelFile()
    }
    LaunchedEffect(excelFile) {
        excelFile?.let { excelSaveLauncher.launch(it.name) }
    }
    val allProjectsText = stringResource(R.string.label_all_projects)
    val exportDaily = rememberFileSaveAction(viewModel::exportDailyPdf)
    val exportPeriod = rememberFileSaveAction(viewModel::exportPeriodPdf)
    val exportExpenses = rememberFileSaveAction { viewModel.exportExpensesPdf(selectedExpensePdfScope) }
    val exportExpensesSummary = rememberFileSaveAction(viewModel::exportExpensesSummaryPdf)
    val exportProject = rememberFileSaveAction(viewModel::exportProjectPdf)

    LaunchedEffect(state.message) {
        state.message?.let { snackbar.showSnackbar(it); viewModel.consumeMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text(stringResource(R.string.reports_title)) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                ChoiceChips(
                    options = ReportTab.entries,
                    selected = state.tab,
                    onSelected = viewModel::setTab,
                    labelOf = { tab ->
                        stringResource(
                            when (tab) {
                                ReportTab.DAILY -> R.string.reports_daily
                                ReportTab.PERIOD -> R.string.reports_period
                                ReportTab.PROJECT -> R.string.reports_project_detail
                                ReportTab.EXPENSES -> R.string.reports_expenses
                            },
                        )
                    },
                )
            }
            item {
                SectionCard(title = stringResource(R.string.label_date_range), icon = Icons.Filled.DateRange) {
                    DateRangeFields(
                        startEpochDay = state.range.startEpochDay,
                        endEpochDay = state.range.endEpochDay,
                        onStartChanged = { viewModel.setRange(it, state.range.endEpochDay) },
                        onEndChanged = { viewModel.setRange(state.range.startEpochDay, it) },
                    )
                    ShootingDropdown(
                        label = stringResource(R.string.label_project_filter),
                        options = listOf(ProjectFilterChoice(null)) +
                            state.projects.map { ProjectFilterChoice(it) },
                        selected = ProjectFilterChoice(state.projects.firstOrNull { it.id == state.projectFilter }),
                        onSelected = { viewModel.setProjectFilter(it.project?.id) },
                        labelOf = { it.project?.name ?: allProjectsText },
                    )
                }
            }
            when (state.tab) {
                ReportTab.DAILY -> {
                    item {
                        val dailySwipeOffset = remember { Animatable(0f) }
                        val dailySwipeScope = rememberCoroutineScope()
                        SectionCard(
                            title = stringResource(R.string.reports_daily),
                            icon = Icons.Filled.Assessment,
                            modifier = Modifier
                                .graphicsLayer { translationX = dailySwipeOffset.value }
                                .pointerInput(state.selectedWorkdayId, state.workdays) {
                                    var drag = 0f
                                    detectHorizontalDragGestures(
                                        onHorizontalDrag = { change, amount ->
                                            change.consume()
                                            drag += amount
                                            val index = state.workdays.indexOfFirst { it.id == state.selectedWorkdayId }
                                            val hasTarget = (drag < 0f && index in 0 until state.workdays.lastIndex) ||
                                                (drag > 0f && index > 0)
                                            val visual = if (hasTarget) {
                                                drag.coerceIn(-size.width.toFloat() * 0.72f, size.width.toFloat() * 0.72f)
                                            } else {
                                                val limit = size.width * 0.18f
                                                sign(drag) * limit * (1f - exp(-abs(drag) / (size.width.coerceAtLeast(1) * 0.45f)))
                                            }
                                            dailySwipeScope.launch { dailySwipeOffset.snapTo(visual) }
                                        },
                                        onDragEnd = {
                                            val index = state.workdays.indexOfFirst { it.id == state.selectedWorkdayId }
                                            when {
                                                drag < -size.width * 0.18f && index >= 0 && index < state.workdays.lastIndex ->
                                                    viewModel.setSelectedWorkday(state.workdays[index + 1].id)
                                                drag > size.width * 0.18f && index > 0 ->
                                                    viewModel.setSelectedWorkday(state.workdays[index - 1].id)
                                            }
                                            dailySwipeScope.launch {
                                                dailySwipeOffset.animateTo(0f, spring(dampingRatio = 0.72f, stiffness = 420f))
                                            }
                                            drag = 0f
                                        },
                                        onDragCancel = {
                                            dailySwipeScope.launch { dailySwipeOffset.animateTo(0f, spring()) }
                                            drag = 0f
                                        },
                                    )
                                },
                        ) {
                            if (state.workdays.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                ShootingDropdown(
                                    label = stringResource(R.string.reports_select_day),
                                    options = state.workdays,
                                    selected = state.workdays.firstOrNull { it.id == state.selectedWorkdayId },
                                    onSelected = { viewModel.setSelectedWorkday(it.id) },
                                    labelOf = ::workdayLabel,
                                )
                                val selected = state.workdays.firstOrNull { it.id == state.selectedWorkdayId }
                                if (selected != null) {
                                    StatRow(stringResource(R.string.label_work_area),
                                        selected.workArea.ifBlank { stringResource(R.string.value_not_set) })
                                    StatRow(stringResource(R.string.label_employer),
                                        selected.employer.ifBlank { stringResource(R.string.value_not_set) })
                                    StatRow(stringResource(R.string.label_supervisor),
                                        selected.supervisor.ifBlank { stringResource(R.string.value_not_set) })
                                    StatRow(stringResource(R.string.label_worker_count),
                                        NumberFormatter.formatInteger(selected.workerCount))
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                                    // Daily summary focuses on the total length only.
                                    StatRow(
                                        label = stringResource(R.string.label_daily_total),
                                        value = NumberFormatter.formatMeters(selected.totalLengthMeters),
                                        emphasised = true,
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.label_cable_breakdown), icon = Icons.Filled.Cable) {
                            val selected = state.workdays.firstOrNull { it.id == state.selectedWorkdayId }
                            val rows = selected?.let {
                                PeriodAggregator.cableBreakdown(listOf(it), state.cableTypes)
                            } ?: emptyList()
                            CableBreakdownRows(rows)
                        }
                    }
                    item {
                        ShootingButton(
                            text = stringResource(R.string.reports_pdf_daily),
                            onClick = exportDaily,
                            enabled = state.workdays.any { it.id == state.selectedWorkdayId },
                            icon = Icons.Filled.PictureAsPdf,
                        )
                    }
                }
                ReportTab.PERIOD -> {
                    item {
                        SectionCard(
                            title = stringResource(R.string.label_period_total),
                            icon = Icons.Filled.QueryStats,
                            subtitle = DateFormatter.formatRange(state.range),
                        ) {
                            StatRow(
                                label = stringResource(R.string.reports_total_length),
                                value = NumberFormatter.formatMeters(state.periodReport.totalLengthMeters),
                                emphasised = true,
                            )
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.label_daily_breakdown), icon = Icons.Filled.CalendarMonth) {
                            if (state.periodReport.dailyBreakdown.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                state.periodReport.dailyBreakdown.forEach { row ->
                                    StatRow(
                                        label = DateFormatter.format(row.dateEpochDay),
                                        value = NumberFormatter.formatMeters(row.totalLengthMeters),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.label_project_breakdown), icon = Icons.Filled.Folder) {
                            if (state.periodReport.projectBreakdown.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                state.periodReport.projectBreakdown.forEach { row ->
                                    StatRow(
                                        label = row.projectName,
                                        value = NumberFormatter.formatMeters(row.totalLengthMeters),
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.label_cable_breakdown)) {
                            CableBreakdownRows(state.periodReport.cableBreakdown)
                        }
                    }
                    item {
                        // Money is a separate block; lengths and amounts are never combined.
                        SectionCard(title = stringResource(R.string.label_expense_summary), icon = Icons.Filled.AccountBalanceWallet) {
                            StatRow(stringResource(R.string.reports_expense_totals),
                                NumberFormatter.formatMoney(state.periodReport.totalExpensesToman, currencyUnit))
                            Text(stringResource(R.string.reports_note_length_money),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    item {
                        ShootingButton(
                            text = stringResource(R.string.reports_pdf_period),
                            onClick = exportPeriod,
                            icon = Icons.Filled.PictureAsPdf,
                        )
                    }
                }
                ReportTab.PROJECT -> {
                    item {
                        SectionCard(title = stringResource(R.string.reports_project_detail), icon = Icons.Filled.Business) {
                            if (state.projectFilter == null) {
                                Text(stringResource(R.string.reports_select_project_detail), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else if (state.workdays.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                state.workdays.sortedBy { it.dateEpochDay }.forEach { workday ->
                                    workday.operations.forEachIndexed { index, operation ->
                                        StatRow(
                                            label = "${DateFormatter.format(workday.dateEpochDay)} | ${index + 1}. ${operation.startType.label} ${operation.startCode} ← ${operation.endType.label} ${operation.endCode}",
                                            value = NumberFormatter.formatMeters(operation.lengthMeters),
                                            hint = "${operation.startMeter} → ${operation.endMeter}",
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item {
                        ShootingButton(
                            text = stringResource(R.string.reports_pdf_project_detail),
                            onClick = exportProject,
                            icon = Icons.Filled.PictureAsPdf,
                            enabled = state.projectFilter != null && state.workdays.isNotEmpty(),
                        )
                    }
                }
                ReportTab.EXPENSES -> {
                    item {
                        SectionCard(title = "سوابق تنخواه دریافتی", icon = Icons.Filled.AccountBalanceWallet) {
                            val visiblePayments = state.pettyCashReceipts
                            if (visiblePayments.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                visiblePayments.forEach { payment ->
                                        androidx.compose.foundation.layout.Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            androidx.compose.foundation.layout.Column {
                                                Text(DateFormatter.format(payment.dateEpochDay), style = MaterialTheme.typography.bodyMedium)
                                                if (payment.description.isNotBlank()) {
                                                    Text(payment.description, style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            Text(
                                                NumberFormatter.formatMoney(payment.amountToman, currencyUnit),
                                                style = MaterialTheme.typography.titleMedium,
                                                color = if (androidx.compose.foundation.isSystemInDarkTheme())
                                                    androidx.compose.ui.graphics.Color(0xFF69F0AE)
                                                else androidx.compose.ui.graphics.Color(0xFF00A85A),
                                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                                            )
                                        }
                                    }
                            }
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.label_expense_summary)) {
                            val approvedTotal = state.financialExpenses
                                .filter { it.status == ExpenseDecisionStatus.APPROVED }
                                .sumOf { it.amountToman }
                            val totalReceived = state.pettyCashReceipts.sumOf { it.amountToman }
                            val cashboxBalance = Math.subtractExact(totalReceived, approvedTotal)
                            StatRow("هزینه‌های تأییدشده",
                                NumberFormatter.formatMoney(approvedTotal, currencyUnit))
                            StatRow("تنخواه دریافتی",
                                NumberFormatter.formatMoney(totalReceived, currencyUnit))
                            StatRow("مانده صندوق تنخواه",
                                NumberFormatter.formatMoney(cashboxBalance, currencyUnit), emphasised = true)
                        }
                    }
                    item {
                        SectionCard(title = stringResource(R.string.reports_expenses), icon = Icons.Filled.ReceiptLong) {
                            val reportExpenses = state.financialExpenses
                            if (reportExpenses.isEmpty()) {
                                EmptyState(stringResource(R.string.label_no_data))
                            } else {
                                reportExpenses.forEach { expense ->
                                    StatRow(
                                        label = "${DateFormatter.format(expense.dateEpochDay)} — ${expense.description}",
                                        value = NumberFormatter.formatMoney(expense.amountToman, currencyUnit),
                                        hint = expense.invoiceNumber.takeIf { it.isNotBlank() }?.let { "فاکتور: $it" },
                                    )
                                }
                            }
                        }
                    }
                    item {
                        SectionCard(title = "محتوای خروجی PDF", icon = Icons.Filled.PictureAsPdf) {
                            ChoiceChips(
                                options = ExpensePdfScope.entries,
                                selected = selectedExpensePdfScope,
                                onSelected = { selectedExpensePdfScope = it },
                                labelOf = { it.label },
                            )
                            val hasExpensesForScope = when (selectedExpensePdfScope) {
                                ExpensePdfScope.ALL -> state.financialExpenses.isNotEmpty()
                                ExpensePdfScope.READY_TO_SUBMIT -> state.financialExpenses.any {
                                    it.status == ExpenseDecisionStatus.READY_TO_SUBMIT
                                }
                                ExpensePdfScope.SENT -> state.financialExpenses.any {
                                    it.status != ExpenseDecisionStatus.READY_TO_SUBMIT
                                }
                            }
                            ShootingButton(
                                text = stringResource(R.string.reports_pdf_expenses),
                                onClick = exportExpenses,
                                icon = Icons.Filled.PictureAsPdf,
                                enabled = hasExpensesForScope,
                            )
                        }
                    }
                    item {
                        SectionCard(title = "خروجی اکسل پرونده ارسال", icon = Icons.Filled.TableView) {
                            val submissionCases = state.submissionCases.sortedByDescending { it.id }
                            val selectedCase = submissionCases.firstOrNull { it.id == selectedSubmissionCaseId }
                                ?: submissionCases.firstOrNull()
                            if (submissionCases.isEmpty()) {
                                EmptyState("هنوز پرونده ارسالی ثبت نشده است.")
                            } else {
                                ShootingSearchableDropdown(
                                    label = "جست‌وجو و انتخاب پرونده",
                                    options = submissionCases,
                                    selected = selectedCase,
                                    onSelected = { selectedSubmissionCaseId = it.id },
                                    labelOf = { "پرونده ${NumberFormatter.formatInteger(it.id.toInt())} · ${NumberFormatter.formatInteger(it.expenseIds.size)} فاکتور" },
                                )
                            }
                            ShootingButton(
                                text = "خروجی اکسل پرونده",
                                onClick = { selectedCase?.let { viewModel.exportExpensesExcel(it.id) } },
                                icon = Icons.Filled.TableView,
                                enabled = selectedCase != null,
                            )
                        }
                    }
                    item {
                        ShootingButton(
                            text = "خروجی خلاصه مدیریتی مالی",
                            onClick = exportExpensesSummary,
                            icon = Icons.Filled.PictureAsPdf,
                        )
                    }
                }
            }
            if (pdfReady) {
                item {
                    ShootingButton(
                        text = "باز کردن فایل PDF",
                        onClick = viewModel::openGeneratedPdf,
                        level = ir.hoboho.shooting.ui.components.ButtonLevel.Outline,
                        icon = Icons.Filled.PictureAsPdf,
                    )
                }
            }
        }
    }
}
