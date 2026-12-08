package ir.hoboho.shooting.domain.report

import ir.hoboho.shooting.core.date.DateRange
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.core.pdf.PdfAlign
import ir.hoboho.shooting.core.pdf.PdfBlock
import ir.hoboho.shooting.core.pdf.PdfColumn
import ir.hoboho.shooting.core.pdf.PdfDocumentSpec
import ir.hoboho.shooting.core.pdf.PdfTextStyle
import ir.hoboho.shooting.domain.model.CableLengthRow
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.CashLedgerEntry
import ir.hoboho.shooting.domain.model.CompanyPayment
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.PeriodReport
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus

/** Scope selected for the detailed financial-expense PDF. */
enum class ExpensePdfScope(val label: String) {
    ALL("همه هزینه‌ها"),
    READY_TO_SUBMIT("فقط آماده ارسال"),
    SENT("فقط ارسال‌شده"),
}

/** One approved expense with its optional work-area context, for financial reporting. */
data class ExpenseReportRow(
    val expense: Expense,
    val workArea: String = "",
)

/**
 * Builds PDF document specs from domain data. Pure Kotlin: every number is
 * formatted here with Persian digits, Jalali dates and the selected currency unit, so the Android PDF
 * engine only has to *draw* text, never interpret business values.
 */
object ReportSpecBuilder {

    private fun operatorHeader(name: String) = listOf("اپراتور: ${name.ifBlank { "ثبت نشده" }}")
    private fun preparerHeader(name: String) = listOf("مسئول تهیه گزارش: ${name.ifBlank { "ثبت نشده" }}")

    private fun persianInt(value: Int) = NumberFormatter.formatInteger(value)
    private fun meters(value: Int) = NumberFormatter.formatMeters(value)
    private fun money(value: Long, unit: CurrencyUnit) = NumberFormatter.formatMoney(value, unit)

    private data class CableGroup(
        val id: Long,
        val operations: List<ShootingOperation>,
        val totalMeters: Int,
    )

    /** Rows for a daily report's cable-type (core-count) breakdown. */
    private fun cableRowsFromOperations(
        operations: List<ShootingOperation>,
        cableTypes: List<CableType>,
    ): List<List<String>> {
        val labels = cableTypes.associateBy { it.id }
        return operations.groupBy { it.cableTypeId }
            .map { (id, ops) -> CableGroup(id, ops, ops.sumOf { it.lengthMeters }) }
            .sortedByDescending { it.totalMeters }
            .map { group ->
                val type = labels[group.id]
                listOf(
                    type?.label ?: persianInt(group.id.toInt()),
                    type?.coreCount?.let { persianInt(it) } ?: NumberFormatter.EM_DASH,
                    persianInt(group.operations.size),
                    NumberFormatter.formatMetersValue(group.totalMeters),
                )
            }
    }

    /** Rows for a period report's pre-aggregated cable breakdown. */
    private fun cableRowsFromReport(breakdown: List<CableLengthRow>): List<List<String>> =
        breakdown.map { row ->
            listOf(
                row.label,
                if (row.coreCount > 0) persianInt(row.coreCount) else NumberFormatter.EM_DASH,
                persianInt(row.operationCount),
                NumberFormatter.formatMetersValue(row.totalLengthMeters),
            )
        }

    /** PDF tables must never render without a body row, even when the source collection is empty. */
    private fun nonEmptyRows(rows: List<List<String>>, columnCount: Int): List<List<String>> =
        rows.ifEmpty {
            listOf(List(columnCount) { NumberFormatter.EM_DASH }.toMutableList().apply {
                this[0] = "موردی ثبت نشده"
            })
        }.map { row -> row.map { value -> value.ifBlank { NumberFormatter.EM_DASH } } }

    private fun nonEmptyInfoRows(rows: List<Pair<String, String>>): List<Pair<String, String>> =
        rows.ifEmpty { listOf("اطلاعات" to "موردی ثبت نشده") }
            .map { (label, value) -> label to value.ifBlank { NumberFormatter.EM_DASH } }

    private fun cableTable(rows: List<List<String>>): PdfBlock.Table = PdfBlock.Table(
        columns = listOf(
            PdfColumn(ReportText.CABLE, 1.6f),
            PdfColumn(ReportText.CORE_COUNT, 1f),
            PdfColumn(ReportText.OPERATION_COUNT, 1f),
            PdfColumn(ReportText.LENGTH, 1f),
        ),
        header = listOf(
            ReportText.CABLE,
            ReportText.CORE_COUNT,
            ReportText.OPERATION_COUNT,
            ReportText.LENGTH,
        ),
        rows = nonEmptyRows(rows, 4),
        caption = ReportText.CABLE_BREAKDOWN,
        aligns = listOf(PdfAlign.START, PdfAlign.CENTER, PdfAlign.CENTER, PdfAlign.CENTER),
    )

    // ------------------------------------------------------------- daily report

    fun daily(workday: Workday, cableTypes: List<CableType>, operatorName: String = ""): PdfDocumentSpec {
        val labels = cableTypes.associateBy { it.id }
        val rows = workday.operations.mapIndexed { index, op ->
            listOf(
                persianInt(index + 1),
                "${op.startType.label}_${op.startCode}",
                persianInt(op.startMeter),
                "${op.endType.label}_${op.endCode}",
                persianInt(op.endMeter),
                labels[op.cableTypeId]?.label ?: persianInt(op.cableTypeId.toInt()),
                NumberFormatter.formatMetersValue(op.lengthMeters),
            )
        }
        val cableRows = cableRowsFromOperations(workday.operations, cableTypes)
        val info = listOf(
            ReportText.PROJECT to workday.projectName,
            ReportText.DATE to DateFormatter.formatLong(workday.dateEpochDay),
            ReportText.WORK_AREA to workday.workArea,
            ReportText.EMPLOYER to workday.employer,
            ReportText.SUPERVISOR to workday.supervisor,
            ReportText.WORKER_COUNT to persianInt(workday.workerCount),
            ReportText.NOTES to workday.notes.ifBlank { NumberFormatter.EM_DASH },
        )
        return PdfDocumentSpec(
            title = ReportText.TITLE_DAILY,
            subtitle = "${workday.projectName} — ${DateFormatter.format(workday.dateEpochDay)}",
            headerLines = operatorHeader(operatorName),
            blocks = buildList {
                add(PdfBlock.KeyValueList(nonEmptyInfoRows(info)))
                add(PdfBlock.Divider())
                // The daily summary still focuses on the total length; cable
                // breakdown is a separate, explicitly labelled table.
                add(
                    PdfBlock.KeyValueList(
                        nonEmptyInfoRows(listOf(ReportText.DAILY_TOTAL to meters(workday.totalLengthMeters))),
                        emphasisedLabels = setOf(ReportText.DAILY_TOTAL),
                    ),
                )
                add(cableTable(cableRows))
                add(PdfBlock.Paragraph(ReportText.OPERATIONS, style = PdfTextStyle.SectionHeader))
                add(
                    PdfBlock.Table(
                        columns = listOf(
                            PdfColumn(ReportText.ROW, 0.5f, 26f),
                            PdfColumn(ReportText.START_POINT, 1.5f),
                            PdfColumn(ReportText.START_METER, 1f),
                            PdfColumn(ReportText.END_POINT, 1.5f),
                            PdfColumn(ReportText.END_METER, 1f),
                            PdfColumn(ReportText.CABLE, 1f),
                            PdfColumn(ReportText.LENGTH, 1f),
                        ),
                        header = listOf(
                            ReportText.ROW, ReportText.START_POINT, ReportText.START_METER,
                            ReportText.END_POINT, ReportText.END_METER, ReportText.CABLE, ReportText.LENGTH,
                        ),
                        rows = nonEmptyRows(rows, 7),
                        aligns = List(7) { PdfAlign.CENTER },
                    ),
                )
                add(PdfBlock.Paragraph(ReportText.LENGTH_NOTE, style = PdfTextStyle.Small))
            },
        )
    }

    // ------------------------------------------------------------ period report

    fun period(
        report: PeriodReport,
        operatorName: String = "",
        currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
    ): PdfDocumentSpec {
        val dailyRows = report.dailyBreakdown.map { row ->
            listOf(DateFormatter.format(row.dateEpochDay), NumberFormatter.formatMetersValue(row.totalLengthMeters))
        }
        val projectRows = report.projectBreakdown.map { row ->
            listOf(row.projectName, NumberFormatter.formatMetersValue(row.totalLengthMeters))
        }
        val cableRows = cableRowsFromReport(report.cableBreakdown)
        return PdfDocumentSpec(
            title = ReportText.TITLE_PERIOD,
            subtitle = "${DateFormatter.formatRange(report.range)} — ${report.projectFilterName ?: ReportText.ALL_PROJECTS}",
            headerLines = operatorHeader(operatorName),
            blocks = buildList {
                add(
                    PdfBlock.KeyValueList(
                        nonEmptyInfoRows(listOf(
                            ReportText.RANGE to DateFormatter.formatRange(report.range),
                            ReportText.PROJECT to (report.projectFilterName ?: ReportText.ALL_PROJECTS),
                            ReportText.PERIOD_TOTAL to meters(report.totalLengthMeters),
                        )),
                        emphasisedLabels = setOf(ReportText.PERIOD_TOTAL),
                    ),
                )
                add(
                    PdfBlock.Table(
                        columns = listOf(PdfColumn(ReportText.DATE, 1f), PdfColumn(ReportText.LENGTH, 1f)),
                        header = listOf(ReportText.DATE, ReportText.LENGTH),
                        rows = nonEmptyRows(dailyRows, 2),
                        caption = ReportText.DAILY_BREAKDOWN,
                        aligns = listOf(PdfAlign.START, PdfAlign.CENTER),
                    ),
                )
                add(
                    PdfBlock.Table(
                        columns = listOf(PdfColumn(ReportText.PROJECT, 1.6f), PdfColumn(ReportText.LENGTH, 1f)),
                        header = listOf(ReportText.PROJECT, ReportText.LENGTH),
                        rows = nonEmptyRows(projectRows, 2),
                        caption = ReportText.PROJECT_BREAKDOWN,
                        aligns = listOf(PdfAlign.START, PdfAlign.CENTER),
                    ),
                )
                add(cableTable(cableRows))
                add(PdfBlock.Paragraph(ReportText.EXPENSE_SUMMARY, style = PdfTextStyle.SectionHeader))
                // Money is a separate block, never combined with length values.
                add(
                    PdfBlock.KeyValueList(
                        nonEmptyInfoRows(buildList {
                            add(ReportText.TOTAL_EXPENSES to money(report.totalExpensesToman, currencyUnit))
                            if (report.includesCompanyReceipts) {
                                add(ReportText.TOTAL_RECEIVED to money(report.receivedToman, currencyUnit))
                                add(ReportText.TOTAL_OUTSTANDING to money(report.outstandingToman, currencyUnit))
                            }
                        }),
                    ),
                )
                add(PdfBlock.Paragraph(ReportText.LENGTH_NOTE, style = PdfTextStyle.Small))
            },
        )
    }

    /** Detailed project-wide operation ledger; each operation carries its own work date. */
    fun projectOperations(
        workdays: List<Workday>,
        project: Project,
        cableTypes: List<CableType>,
        range: DateRange,
        operatorName: String = "",
    ): PdfDocumentSpec {
        val cableLabels = cableTypes.associateBy { it.id }
        val rows = workdays.sortedBy { it.dateEpochDay }.flatMap { workday ->
            workday.operations.mapIndexed { index, operation ->
                listOf(
                    DateFormatter.format(workday.dateEpochDay),
                    workday.workArea.ifBlank { NumberFormatter.EM_DASH },
                    "${operation.startType.label}_${operation.startCode}",
                    persianInt(operation.startMeter),
                    "${operation.endType.label}_${operation.endCode}",
                    persianInt(operation.endMeter),
                    cableLabels[operation.cableTypeId]?.label ?: persianInt(operation.cableTypeId.toInt()),
                    NumberFormatter.formatMetersValue(operation.lengthMeters),
                )
            }
        }
        val first = workdays.minByOrNull { it.dateEpochDay }
        return PdfDocumentSpec(
            title = "ریز کارکرد پروژه",
            subtitle = "${project.name} — ${DateFormatter.formatRange(range)}",
            headerLines = operatorHeader(operatorName),
            blocks = buildList {
                add(PdfBlock.KeyValueList(nonEmptyInfoRows(listOf(
                    ReportText.PROJECT to project.name,
                    ReportText.EMPLOYER to (project.employer.ifBlank { first?.employer ?: NumberFormatter.EM_DASH }),
                    ReportText.SUPERVISOR to (project.supervisor.ifBlank { first?.supervisor ?: NumberFormatter.EM_DASH }),
                    ReportText.RANGE to DateFormatter.formatRange(range),
                ))))
                add(PdfBlock.Table(
                    columns = listOf(
                        PdfColumn(ReportText.DATE, 1f),
                        PdfColumn(ReportText.WORK_AREA, 1.2f),
                        PdfColumn(ReportText.START_POINT, 1.2f),
                        PdfColumn(ReportText.START_METER, 0.65f),
                        PdfColumn(ReportText.END_POINT, 1.2f),
                        PdfColumn(ReportText.END_METER, 0.65f),
                        PdfColumn(ReportText.CABLE, 0.85f),
                        PdfColumn(ReportText.LENGTH, 0.75f),
                    ),
                    header = listOf(ReportText.DATE, ReportText.WORK_AREA, ReportText.START_POINT, ReportText.START_METER, ReportText.END_POINT, ReportText.END_METER, ReportText.CABLE, ReportText.LENGTH),
                    rows = nonEmptyRows(rows, 8),
                    caption = ReportText.OPERATIONS,
                    aligns = List(8) { PdfAlign.CENTER },
                ))
                add(PdfBlock.Paragraph(ReportText.LENGTH_NOTE, style = PdfTextStyle.Small))
            },
        )
    }

    // ----------------------------------------------------------- expense report

    fun expenses(
        rows: List<ExpenseReportRow>,
        range: DateRange,
        companyPayments: List<CompanyPayment> = emptyList(),
        projectScoped: Boolean = false,
        cashLedger: List<CashLedgerEntry> = emptyList(),
        operatorName: String = "",
        currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
    ): PdfDocumentSpec {
        val approved = rows.filter { it.expense.companyApproved }
        val expenseRows = approved.mapIndexed { index, row ->
            val expense = row.expense
            listOf(
                persianInt(index + 1),
                DateFormatter.format(expense.dateEpochDay),
                expense.description.ifBlank { NumberFormatter.EM_DASH },
                NumberFormatter.formatMoneyValue(expense.amountToman, currencyUnit),
            )
        }
        val totalApproved = approved.sumOf { it.expense.amountToman }
        val receipts = companyPayments.filter { it.dateEpochDay in range.startEpochDay..range.endEpochDay }
        val received = receipts.sumOf { it.amountToman }
        val balance = Math.subtractExact(received, totalApproved)
        val receiptRows = receipts.map { receipt ->
            listOf(
                DateFormatter.format(receipt.dateEpochDay),
                receipt.receiptReference.ifBlank { receipt.note.ifBlank { NumberFormatter.EM_DASH } },
                NumberFormatter.formatMoneyValue(receipt.amountToman, currencyUnit),
            )
        }
        return PdfDocumentSpec(
            title = ReportText.TITLE_EXPENSES,
            subtitle = DateFormatter.formatRange(range),
            headerLines = preparerHeader(operatorName) + "شماره گزارش: FIN-${range.startEpochDay}-${range.endEpochDay}",
            blocks = listOf(
                PdfBlock.KeyValueList(
                    nonEmptyInfoRows(
                        listOf(
                            "جمع هزینه‌های تأییدشده" to money(totalApproved, currencyUnit),
                            "تنخواه دریافتی" to money(received, currencyUnit),
                            "مانده صندوق تنخواه" to money(balance, currencyUnit),
                        ),
                    ),
                    emphasisedLabels = setOf("مانده صندوق تنخواه"),
                ),
                PdfBlock.Table(
                    columns = listOf(
                        PdfColumn(ReportText.ROW, 0.5f, 26f),
                        PdfColumn(ReportText.DATE, 1f),
                        PdfColumn(ReportText.DESCRIPTION, 2.5f),
                        PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1.1f),
                    ),
                    header = listOf(
                        ReportText.ROW, ReportText.DATE, ReportText.DESCRIPTION,
                        "${ReportText.AMOUNT} (${currencyUnit.label})",
                    ),
                    rows = nonEmptyRows(expenseRows, 4),
                    caption = "فهرست هزینه‌ها",
                    aligns = List(4) { PdfAlign.CENTER },
                ),
                PdfBlock.Table(
                    columns = listOf(
                        PdfColumn(ReportText.DATE, 1f),
                        PdfColumn("توضیحات", 2f),
                        PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1f),
                    ),
                    header = listOf(
                        ReportText.DATE, "توضیحات", "${ReportText.AMOUNT} (${currencyUnit.label})",
                    ),
                    rows = nonEmptyRows(receiptRows, 3),
                    caption = "تنخواه‌های دریافتی",
                    aligns = listOf(PdfAlign.CENTER, PdfAlign.START, PdfAlign.CENTER),
                ),
                PdfBlock.SignatureBlock(preparerName = operatorName),
            ),
        )
    }

    /** Concise executive view calculated from the same expense and receipt rows as the detailed report. */
    fun expensesExecutiveSummary(
        rows: List<ExpenseReportRow>,
        companyPayments: List<CompanyPayment>,
        range: DateRange,
        projectScoped: Boolean = false,
        cashLedger: List<CashLedgerEntry> = emptyList(),
        operatorName: String = "",
        currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
    ): PdfDocumentSpec {
        val approved = rows.filter { it.expense.companyApproved }
        val totalApproved = approved.sumOf { it.expense.amountToman }
        val receipts = companyPayments.filter { it.dateEpochDay in range.startEpochDay..range.endEpochDay }
        val totalReceived = receipts.sumOf { it.amountToman }
        val balance = Math.subtractExact(totalReceived, totalApproved)
        val expenseRows = approved.map { row ->
            listOf(
                DateFormatter.format(row.expense.dateEpochDay),
                row.expense.description.ifBlank { NumberFormatter.EM_DASH },
                NumberFormatter.formatMoneyValue(row.expense.amountToman, currencyUnit),
            )
        }
        val receiptRows = receipts.map { receipt ->
            listOf(
                DateFormatter.format(receipt.dateEpochDay),
                receipt.receiptReference.ifBlank { receipt.note.ifBlank { NumberFormatter.EM_DASH } },
                NumberFormatter.formatMoneyValue(receipt.amountToman, currencyUnit),
            )
        }
        return PdfDocumentSpec(
            title = "خلاصه مالی",
            subtitle = DateFormatter.formatRange(range),
            headerLines = preparerHeader(operatorName) + "شماره گزارش: FIN-${range.startEpochDay}-${range.endEpochDay}",
            blocks = listOf(
                PdfBlock.KeyValueList(
                    nonEmptyInfoRows(
                        listOf(
                            "جمع هزینه‌های تأییدشده" to money(totalApproved, currencyUnit),
                            "تنخواه دریافتی" to money(totalReceived, currencyUnit),
                            "مانده صندوق تنخواه" to money(balance, currencyUnit),
                            "کسری صندوق" to money((-balance).coerceAtLeast(0L), currencyUnit),
                        ),
                    ),
                    emphasisedLabels = setOf("مانده صندوق تنخواه", "کسری صندوق"),
                ),
                PdfBlock.Table(
                    columns = listOf(
                        PdfColumn(ReportText.DATE, 1f),
                        PdfColumn(ReportText.DESCRIPTION, 2f),
                        PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1f),
                    ),
                    header = listOf(
                        ReportText.DATE, ReportText.DESCRIPTION,
                        "${ReportText.AMOUNT} (${currencyUnit.label})",
                    ),
                    rows = nonEmptyRows(expenseRows, 3),
                    caption = "فهرست هزینه‌ها",
                ),
                PdfBlock.Table(
                    columns = listOf(
                        PdfColumn(ReportText.DATE, 1f),
                        PdfColumn("توضیحات", 2f),
                        PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1f),
                    ),
                    header = listOf(
                        ReportText.DATE, "توضیحات",
                        "${ReportText.AMOUNT} (${currencyUnit.label})",
                    ),
                    rows = nonEmptyRows(receiptRows, 3),
                    caption = "تنخواه‌های دریافتی",
                ),
                PdfBlock.SignatureBlock(preparerName = operatorName),
            ),
        )
    }


    /**
     * Detailed financial ledger. READY_TO_SUBMIT expenses are shown separately
     * from every expense that has entered a submission (SUBMITTED/APPROVED/REJECTED).
     * The default ALL scope keeps both groups in one report with independent subtotals.
     */
    fun financialExpenses(
        expenses: List<FinancialExpense>,
        range: DateRange,
        companyPayments: List<CompanyPayment> = emptyList(),
        operatorName: String = "",
        currencyUnit: CurrencyUnit = CurrencyUnit.TOMAN,
        scope: ExpensePdfScope = ExpensePdfScope.ALL,
    ): PdfDocumentSpec {
        val inRange = expenses.filter {
            it.dateEpochDay in range.startEpochDay..range.endEpochDay
        }.sortedWith(compareBy<FinancialExpense> { it.dateEpochDay }.thenBy { it.id })
        val ready = inRange.filter { it.status == ExpenseDecisionStatus.READY_TO_SUBMIT }
        val sent = inRange.filter { it.status != ExpenseDecisionStatus.READY_TO_SUBMIT }
        val visibleGroups = when (scope) {
            ExpensePdfScope.ALL -> listOf(
                "هزینه‌های آماده ارسال" to ready,
                "هزینه‌های ارسال‌شده" to sent,
            )
            ExpensePdfScope.READY_TO_SUBMIT -> listOf("هزینه‌های آماده ارسال" to ready)
            ExpensePdfScope.SENT -> listOf("هزینه‌های ارسال‌شده" to sent)
        }
        val approvedTotal = inRange
            .filter { it.status == ExpenseDecisionStatus.APPROVED }
            .sumOf { it.amountToman }
        val receipts = companyPayments.filter {
            it.dateEpochDay in range.startEpochDay..range.endEpochDay
        }
        val received = receipts.sumOf { it.amountToman }
        val balance = Math.subtractExact(received, approvedTotal)
        val totalReady = ready.sumOf { it.amountToman }
        val totalSent = sent.sumOf { it.amountToman }
        val totalVisible = visibleGroups.flatMap { it.second }.sumOf { it.amountToman }

        fun statusLabel(status: ExpenseDecisionStatus): String = when (status) {
            ExpenseDecisionStatus.READY_TO_SUBMIT -> "آماده ارسال"
            ExpenseDecisionStatus.SUBMITTED -> "در انتظار پاسخ"
            ExpenseDecisionStatus.APPROVED -> "تأییدشده"
            ExpenseDecisionStatus.REJECTED -> "ردشده"
        }

        fun expenseTable(title: String, group: List<FinancialExpense>): PdfBlock.Table {
            val rows = group.mapIndexed { index, expense ->
                listOf(
                    persianInt(index + 1),
                    DateFormatter.format(expense.dateEpochDay),
                    expense.invoiceNumber.ifBlank { NumberFormatter.EM_DASH },
                    expense.description.ifBlank { NumberFormatter.EM_DASH },
                    NumberFormatter.formatMoneyValue(expense.amountToman, currencyUnit),
                    statusLabel(expense.status),
                )
            }
            return PdfBlock.Table(
                columns = listOf(
                    PdfColumn(ReportText.ROW, 0.45f, 22f),
                    PdfColumn(ReportText.DATE, 0.8f),
                    PdfColumn("شماره فاکتور", 0.9f),
                    PdfColumn(ReportText.DESCRIPTION, 2.0f),
                    PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1.0f),
                    PdfColumn(ReportText.STATUS, 0.95f),
                ),
                header = listOf(
                    ReportText.ROW, ReportText.DATE, "شماره فاکتور", ReportText.DESCRIPTION,
                    "${ReportText.AMOUNT} (${currencyUnit.label})", ReportText.STATUS,
                ),
                rows = nonEmptyRows(rows, 6),
                caption = title,
                aligns = List(6) { PdfAlign.CENTER },
            )
        }

        val summaryEntries = when (scope) {
            ExpensePdfScope.ALL -> listOf(
                "تعداد آماده ارسال" to persianInt(ready.size),
                "جمع آماده ارسال" to money(totalReady, currencyUnit),
                "تعداد ارسال‌شده" to persianInt(sent.size),
                "جمع ارسال‌شده" to money(totalSent, currencyUnit),
                "جمع کل هزینه‌ها" to money(Math.addExact(totalReady, totalSent), currencyUnit),
            )
            ExpensePdfScope.READY_TO_SUBMIT -> listOf(
                "تعداد آماده ارسال" to persianInt(ready.size),
                "جمع آماده ارسال" to money(totalReady, currencyUnit),
            )
            ExpensePdfScope.SENT -> listOf(
                "تعداد ارسال‌شده" to persianInt(sent.size),
                "جمع ارسال‌شده" to money(totalSent, currencyUnit),
            )
        } + listOf(
            "تنخواه دریافتی" to money(received, currencyUnit),
            "هزینه‌های تأییدشده" to money(approvedTotal, currencyUnit),
            "مانده صندوق تنخواه" to money(balance, currencyUnit),
        )

        val receiptRows = receipts.map { receipt ->
            listOf(
                DateFormatter.format(receipt.dateEpochDay),
                receipt.receiptReference.ifBlank { receipt.note.ifBlank { NumberFormatter.EM_DASH } },
                NumberFormatter.formatMoneyValue(receipt.amountToman, currencyUnit),
            )
        }

        return PdfDocumentSpec(
            title = ReportText.TITLE_EXPENSES,
            subtitle = DateFormatter.formatRange(range),
            headerLines = preparerHeader(operatorName) +
                "شماره گزارش: FIN-${range.startEpochDay}-${range.endEpochDay}",
            blocks = buildList {
                add(
                    PdfBlock.KeyValueList(
                        nonEmptyInfoRows(summaryEntries),
                        emphasisedLabels = setOf("جمع کل هزینه‌ها", "مانده صندوق تنخواه"),
                    ),
                )
                visibleGroups.forEach { (title, group) ->
                    add(expenseTable(title, group))
                    add(
                        PdfBlock.KeyValueList(
                            listOf(
                                "تعداد $title" to persianInt(group.size),
                                "جمع $title" to money(group.sumOf { it.amountToman }, currencyUnit),
                            ),
                            emphasisedLabels = setOf("جمع $title"),
                        ),
                    )
                }
                add(
                    PdfBlock.Table(
                        columns = listOf(
                            PdfColumn(ReportText.DATE, 1f),
                            PdfColumn("توضیحات", 2f),
                            PdfColumn("${ReportText.AMOUNT} (${currencyUnit.label})", 1f),
                        ),
                        header = listOf(
                            ReportText.DATE, "توضیحات", "${ReportText.AMOUNT} (${currencyUnit.label})",
                        ),
                        rows = nonEmptyRows(receiptRows, 3),
                        caption = "تنخواه‌های دریافتی",
                        aligns = listOf(PdfAlign.CENTER, PdfAlign.START, PdfAlign.CENTER),
                    ),
                )
                add(PdfBlock.SignatureBlock(preparerName = operatorName))
            },
        )
    }

}
