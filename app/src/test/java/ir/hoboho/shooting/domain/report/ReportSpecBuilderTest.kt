package ir.hoboho.shooting.domain.report

import ir.hoboho.shooting.core.date.DateRange
import ir.hoboho.shooting.core.pdf.PdfBlock
import ir.hoboho.shooting.domain.PeriodAggregator
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.PointType
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ReferenceData
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.Workday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportSpecBuilderTest {

    private val cableTypes = ReferenceData.DEFAULT_CABLE_CORES.mapIndexed { i, core ->
        CableType(id = i + 1L, coreCount = core, label = ReferenceData.cableLabel(core))
    }

    private fun operation(cableId: Long, length: Int) = ShootingOperation(
        startType = PointType.ODC,
        startCode = "ODC-1",
        startMeter = length + 100,
        endType = PointType.FAT,
        endCode = "FAT-2",
        endMeter = 100,
        cableTypeId = cableId,
        lengthMeters = length,
    )

    @Test
    fun pointTypeLabels_useShortReportNames() {
        assertEquals("HH", PointType.HANDHOLE.label)
        assertEquals("MH", PointType.MANHOLE.label)
    }

    @Test
    fun dailyReport_containsProjectInfoTotalAndCableBreakdown() {
        val workday = Workday(
            projectId = 1L, projectName = "پروژه الف", dateEpochDay = 20_759L,
            workArea = "منطقه ۳", employer = "شرکت مخابرات", supervisor = "مهندس رضایی",
            workerCount = 4, notes = "هوای بارانی",
            operations = listOf(operation(cableId = 3L, length = 800)),
            totalLengthMeters = 800,
        )
        val spec = ReportSpecBuilder.daily(workday, cableTypes, operatorName = "علی رضایی")
        assertTrue(spec.headerLines.single().contains("اپراتور: علی رضایی"))
        assertEquals(ReportText.TITLE_DAILY, spec.title)
        assertTrue(spec.blocks.filterIsInstance<PdfBlock.KeyValueList>()
            .flatMap { it.entries }.any { it.first == ReportText.DAILY_TOTAL && it.second.contains("۸۰۰") })
        assertTrue(spec.blocks.filterIsInstance<PdfBlock.KeyValueList>()
            .flatMap { it.entries }.any { it.first == ReportText.PROJECT && it.second == "پروژه الف" })

        val tables = spec.blocks.filterIsInstance<PdfBlock.Table>()
        assertTrue(tables.any { it.caption == ReportText.CABLE_BREAKDOWN && it.rows.single()[3] == "۸۰۰" })
        val operationsTable = tables.single { it.header.size == 7 }
        assertEquals(listOf(
            ReportText.ROW, ReportText.START_POINT, ReportText.START_METER,
            ReportText.END_POINT, ReportText.END_METER, ReportText.CABLE, ReportText.LENGTH,
        ), operationsTable.header)
        assertEquals("ODC_ODC-1", operationsTable.rows.single()[1])
        assertEquals("FAT_FAT-2", operationsTable.rows.single()[3])
        assertEquals("۸۰۰", operationsTable.rows.single()[6])
        assertEquals("۶ کور", operationsTable.rows.single()[5])
    }

    @Test
    fun dailySummary_keepsTotalAndAddsSeparateCableBreakdown() {
        val spec = ReportSpecBuilder.daily(
            Workday(projectId = 1L, projectName = "الف", dateEpochDay = 20_759L, totalLengthMeters = 10),
            cableTypes,
        )
        val labels = spec.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }.map { it.first }
        assertTrue(ReportText.DAILY_TOTAL in labels)
        assertTrue(ReportText.OPERATION_COUNT !in labels)
        assertTrue(ReportText.CABLE_BREAKDOWN !in labels)
        val cableTable = spec.blocks.filterIsInstance<PdfBlock.Table>()
            .single { it.caption == ReportText.CABLE_BREAKDOWN }
        assertEquals("موردی ثبت نشده", cableTable.rows.single().first())
    }

    @Test
    fun projectOperations_mergesPointAndCodeAndOmitsRowColumn() {
        val workday = Workday(
            projectId = 1L,
            projectName = "پروژه الف",
            dateEpochDay = 20_759L,
            workArea = "محدوده روز اول",
            operations = listOf(
                operation(cableId = 3L, length = 800).copy(
                    startType = PointType.HANDHOLE,
                    startCode = "123",
                    endType = PointType.MANHOLE,
                    endCode = "456",
                ),
            ),
            totalLengthMeters = 800,
        )
        val spec = ReportSpecBuilder.projectOperations(
            workdays = listOf(workday),
            project = Project(name = "پروژه الف"),
            cableTypes = cableTypes,
            range = DateRange(20_759L, 20_759L),
        )
        assertTrue(spec.headerLines.single().startsWith("اپراتور:"))
        val table = spec.blocks.filterIsInstance<PdfBlock.Table>().single()
        assertEquals(listOf(
            ReportText.DATE, ReportText.WORK_AREA, ReportText.START_POINT, ReportText.START_METER,
            ReportText.END_POINT, ReportText.END_METER, ReportText.CABLE, ReportText.LENGTH,
        ), table.header)
        assertTrue(ReportText.ROW !in table.header)
        assertEquals("محدوده روز اول", table.rows.single()[1])
        assertEquals("HH_123", table.rows.single()[2])
        assertEquals("MH_456", table.rows.single()[4])
        assertEquals(8, table.rows.single().size)
    }

    @Test
    fun periodReport_keepsLengthAndMoneyInSeparateBlocks() {
        val workdays = listOf(
            Workday(
                projectId = 1L, projectName = "الف", dateEpochDay = 20_759L,
                workArea = "محدوده معلم", notes = "یادداشت روزانه",
                operations = listOf(operation(cableId = 3L, length = 520)),
                totalLengthMeters = 520,
            ),
        )
        val expenses = listOf(
            Expense(dateEpochDay = 20_759L, categoryId = 1L, amountToman = 1_000_000L, companyApproved = true),
        )
        val report = PeriodAggregator.build(
            DateRange(20_759L, 20_759L),
            workdays = workdays,
            expenses = expenses,
            cableTypes = cableTypes,
        )
        val spec = ReportSpecBuilder.period(report)
        assertEquals(ReportText.TITLE_PERIOD, spec.title)
        val tables = spec.blocks.filterIsInstance<PdfBlock.Table>()
        assertEquals(3, tables.size) // daily + project + cable breakdown
        val dailyTable = tables.single { it.caption == ReportText.DAILY_BREAKDOWN }
        assertEquals(listOf(ReportText.DATE, ReportText.LENGTH, ReportText.DAILY_NOTES), dailyTable.header)
        assertEquals(64f, dailyTable.columns[0].minWidthPt)
        assertEquals(56f, dailyTable.columns[1].minWidthPt)
        assertEquals(3.0f, dailyTable.columns[2].weight)
        assertEquals(3, dailyTable.rows.single().size)
        assertEquals("محدوده معلم: «یادداشت روزانه»", dailyTable.rows.single()[2])
        assertTrue(tables.any { it.caption == ReportText.CABLE_BREAKDOWN && it.rows.single()[3] == "۵۲۰" })
        val kvLabels = spec.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }
        assertTrue(kvLabels.any { it.first == ReportText.PERIOD_TOTAL && it.second.contains("۵۲۰") })
        assertTrue(kvLabels.none { it.first in setOf(
            ReportText.TOTAL_EXPENSES,
            ReportText.TOTAL_RECEIVED,
            ReportText.TOTAL_OUTSTANDING,
        ) })
        assertTrue(spec.blocks.none { block ->
            block is PdfBlock.Paragraph && block.text == ReportText.EXPENSE_SUMMARY
        })
    }

    @Test
    fun expenseReport_listsOnlyApprovedExpensesAndPettyCashReceipts() {
        val expense = Expense(
            dateEpochDay = 20_759L, categoryId = 1L, categoryName = "سوخت خودرو",
            amountToman = 1_000_000L, description = "بنزین", companyApproved = true,
        )
        val reversal = ir.hoboho.shooting.domain.model.CashLedgerEntry(
            uuid = "reversal", idempotencyKey = "expense:one:reversal:1",
            originType = "REVERSAL", originId = 1L, amountToman = 1_000_000L,
            dateEpochDay = 20_759L, description = "برگشت هزینه", createdAt = 1L,
        )
        val spec = ReportSpecBuilder.expenses(
            listOf(ExpenseReportRow(expense)), DateRange(20_759L, 20_760L),
            cashLedger = listOf(reversal),
        )
        assertEquals(ReportText.TITLE_EXPENSES, spec.title)
        assertTrue(spec.headerLines.first().contains("مسئول تهیه گزارش"))
        assertTrue(spec.blocks.any { it is PdfBlock.SignatureBlock })
        val tables = spec.blocks.filterIsInstance<PdfBlock.Table>()
        assertEquals(2, tables.size)
        assertEquals("۱٬۰۰۰٬۰۰۰", tables[0].rows.single()[3])
        val labels = spec.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }.map { it.first }
        assertTrue(labels.contains("مانده صندوق تنخواه"))
        assertTrue(labels.none { it.contains("برگشت") || it.contains("دسته‌بندی") || it.contains("پروژه") })
    }

    @Test
    fun financialPdfUsesSelectedCurrencyForValuesAndColumnLabels() {
        val expense = Expense(
            dateEpochDay = 20_759L, categoryId = 1L, categoryName = "سوخت خودرو",
            amountToman = 1_000_000L, description = "بنزین", companyApproved = true,
        )
        val range = DateRange(20_759L, 20_760L)
        val spec = ReportSpecBuilder.expenses(
            listOf(ExpenseReportRow(expense)), range, currencyUnit = CurrencyUnit.RIAL,
        )
        val entries = spec.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }
        assertTrue(entries.any { it.second == "۱۰٬۰۰۰٬۰۰۰ ریال" })
        val expenseTable = spec.blocks.filterIsInstance<PdfBlock.Table>().first()
        assertTrue(expenseTable.header.last().contains("ریال"))
        assertEquals("۱۰٬۰۰۰٬۰۰۰", expenseTable.rows.single().last())

        val summary = ReportSpecBuilder.expensesExecutiveSummary(
            listOf(ExpenseReportRow(expense)), emptyList(), range, currencyUnit = CurrencyUnit.RIAL,
        )
        val summaryEntries = summary.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }
        assertTrue(summaryEntries.any { it.second == "۱۰٬۰۰۰٬۰۰۰ ریال" })
    }

    @Test
    fun financialExecutiveSummaryUsesApprovedExpensesAndCompanyReceipts() {
        val expense = Expense(
            dateEpochDay = 20_759L, categoryId = 1L, categoryName = "سوخت خودرو",
            amountToman = 13_000_000L, description = "سوخت", companyApproved = true,
            projectName = "پروژه الف",
        )
        val receipt = ir.hoboho.shooting.domain.model.CompanyPayment(
            amountToman = 10_000_000L, dateEpochDay = 20_759L, receiptReference = "رسید ۱",
        )
        val spec = ReportSpecBuilder.expensesExecutiveSummary(
            listOf(ExpenseReportRow(expense)), listOf(receipt), DateRange(20_759L, 20_759L),
        )
        val entries = spec.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }
        assertTrue(spec.headerLines.first().contains("مسئول تهیه گزارش"))
        assertTrue(spec.blocks.any { it is PdfBlock.SignatureBlock })
        assertTrue(entries.any { it.first == "مانده صندوق تنخواه" })
        assertTrue(entries.any { it.first == "کسری صندوق" && it.second.contains("۳٬۰۰۰٬۰۰۰") })
    }

    @Test
    fun projectScopedFinancialReportsStillUseGlobalFinancialPosition() {
        val expense = Expense(dateEpochDay = 20_759L, categoryId = 1L, amountToman = 100L,
            companyApproved = true, projectName = "الف")
        val receipt = ir.hoboho.shooting.domain.model.CompanyPayment(amountToman = 1000L, dateEpochDay = 20_759L)
        val rows = listOf(ExpenseReportRow(expense))
        val range = DateRange(20_759L, 20_759L)
        val detailed = ReportSpecBuilder.expenses(rows, range, listOf(receipt), projectScoped = true)
        val summary = ReportSpecBuilder.expensesExecutiveSummary(rows, listOf(receipt), range, projectScoped = true)
        for (report in listOf(detailed, summary)) {
            val entries = report.blocks.filterIsInstance<PdfBlock.KeyValueList>().flatMap { it.entries }
            assertTrue(entries.any { it.first.contains("دریافتی") })
            assertTrue(entries.any { it.first == "مانده صندوق تنخواه" })
        }
    }

}
