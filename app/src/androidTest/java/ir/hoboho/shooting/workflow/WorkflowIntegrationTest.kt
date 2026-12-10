package ir.hoboho.shooting.workflow

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import ir.hoboho.shooting.core.backup.AppInfo
import ir.hoboho.shooting.core.backup.BackupCodec
import ir.hoboho.shooting.core.backup.BackupException
import ir.hoboho.shooting.core.backup.BackupManager
import ir.hoboho.shooting.core.backup.BackupMapper
import ir.hoboho.shooting.core.backup.BackupReadResult
import ir.hoboho.shooting.core.common.Clock
import ir.hoboho.shooting.core.date.DateRange
import ir.hoboho.shooting.core.pdf.PdfDocumentSpec
import ir.hoboho.shooting.core.pdf.PdfReportEngine
import ir.hoboho.shooting.data.local.ShootingDatabase
import ir.hoboho.shooting.data.repository.BackupRepositoryImpl
import ir.hoboho.shooting.data.repository.ExpenseRepositoryImpl
import ir.hoboho.shooting.data.repository.FinancialRepositoryImpl
import ir.hoboho.shooting.data.repository.ProjectRepositoryImpl
import ir.hoboho.shooting.data.repository.ReferenceRepositoryImpl
import ir.hoboho.shooting.data.repository.SettingsRepositoryImpl
import ir.hoboho.shooting.data.repository.WorkdayRepositoryImpl
import ir.hoboho.shooting.di.SeedCallback
import ir.hoboho.shooting.domain.PeriodAggregator
import ir.hoboho.shooting.domain.backup.RestoreStrategy
import ir.hoboho.shooting.domain.model.PointType
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.ExpenseDecisionRequest
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.domain.report.ExpenseReportRow
import ir.hoboho.shooting.domain.report.ReportSpecBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * End-to-end on-device verification of the workflows the brief calls out:
 * daily reporting (including a reversed reel), company receipts and ledger reconciliation,
 * separation of length and money, all three PDF exports and a versioned,
 * previewed backup/restore round trip.
 *
 * These are automated integration checks, not a human visual inspection.
 */
@RunWith(AndroidJUnit4::class)
class WorkflowIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: ShootingDatabase

    /** Advances on every read so generated backup filenames remain deterministic. */
    private var now = 1_700_000_000_000L
    private val clock = object : Clock {
        override fun nowEpochMilli(): Long = now.also { now += 1_000L }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "backups").deleteRecursively()
        File(context.filesDir, "qa").deleteRecursively()
        db = Room.inMemoryDatabaseBuilder(context, ShootingDatabase::class.java)
            .addCallback(SeedCallback)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() = db.close()

    private fun projects() = ProjectRepositoryImpl(db.projectDao(), clock)

    private fun workdays() = WorkdayRepositoryImpl(
        db, db.workdayDao(), db.operationDao(), db.projectDao(), db.cableTypeDao(), clock,
    )

    private fun financials() = FinancialRepositoryImpl(
        db, db.pettyCashReceiptDao(), db.financialExpenseDao(), db.expenseSubmissionDao(), clock,
    )

    private fun expenses() = ExpenseRepositoryImpl(financials())

    private fun references() = ReferenceRepositoryImpl(db.cableTypeDao())

    private fun backups() = BackupRepositoryImpl(
        db, db.projectDao(), db.workdayDao(), db.operationDao(), db.cableTypeDao(),
        db.appSettingDao(), db.pettyCashReceiptDao(), db.financialExpenseDao(), db.expenseSubmissionDao(),
    )

    private fun settings() = SettingsRepositoryImpl(db.appSettingDao())

    private fun manager() = BackupManager(context, backups(), settings(), clock)

    /** App-private but reachable from CI via `run-as`; no storage permission needed. */
    private fun outputDir(): File = File(context.filesDir, "qa").apply { mkdirs() }

    private fun operation(cableId: Long, start: Int, end: Int) = ShootingOperation(
        startType = PointType.ODC,
        startCode = "A$start",
        startMeter = start,
        endType = PointType.FAT,
        endCode = "B$end",
        endMeter = end,
        cableTypeId = cableId,
    )

    private fun render(spec: PdfDocumentSpec, name: String): File {
        val file = File(outputDir(), name)
        if (file.exists()) file.delete()
        PdfReportEngine(context).render(spec, file)
        assertReadablePdf(file)
        publishToHost(file)
        return file
    }

    /**
     * Gradle uninstalls the APKs after connectedAndroidTest, so app-private
     * files disappear. MediaStore.Downloads is public storage that survives the
     * uninstall; CI pulls these samples from Download/ShootingQA.
     */
    private fun publishToHost(file: File) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, file.name)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/ShootingQA",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
    }

    /** A PDF that opens in Android's renderer and actually contains dark text. */
    private fun assertReadablePdf(file: File) {
        assertThat(file.exists()).isTrue()
        assertThat(file.length()).isGreaterThan(1_000L)
        val header = file.inputStream().use { stream ->
            ByteArray(5).also { bytes -> stream.read(bytes) }
        }
        assertThat(String(header, Charsets.US_ASCII)).isEqualTo("%PDF-")

        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = PdfRenderer(descriptor)
        try {
            assertThat(renderer.pageCount).isAtLeast(1)
            val page = renderer.openPage(0)
            val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            page.close()

            var darkSamples = 0
            for (y in 0 until bitmap.height step 4) {
                for (x in 0 until bitmap.width step 4) {
                    val pixel = bitmap.getPixel(x, y)
                    if (Color.red(pixel) < 180 && Color.green(pixel) < 180 && Color.blue(pixel) < 180) {
                        darkSamples++
                    }
                }
            }
            assertThat(darkSamples).isGreaterThan(20)
        } finally {
            renderer.close()
            descriptor.close()
        }
    }

    @Test
    fun dailyWorkflow_reverseReelAndMultipleReportsSameDate_andDailyPdf() = runBlocking {
        val projectId = projects().save(
            Project(name = "پروژه الف", workArea = "منطقه ۱", employer = "کارفرما", supervisor = "سرپرست"),
        )
        val cableId = db.cableTypeDao().getByCoreCount(24)!!.id
        val day = 20_700L
        val workdayId = workdays().save(
            Workday(
                projectId = projectId,
                dateEpochDay = day,
                workArea = "منطقه ۱",
                employer = "کارفرما",
                supervisor = "سرپرست",
                workerCount = 4,
                notes = "قرقره معکوس",
            ),
            listOf(
                operation(cableId, start = 1_000, end = 200),
                operation(cableId, start = 0, end = 125),
            ),
        )

        val detail = workdays().getWorkday(workdayId)!!
        assertThat(detail.projectName).isEqualTo("پروژه الف")
        assertThat(detail.operations.map { it.lengthMeters }).containsExactly(800, 125).inOrder()
        assertThat(detail.totalLengthMeters).isEqualTo(925)

        val secondWorkdayId = workdays().save(
            Workday(projectId = projectId, dateEpochDay = day, workArea = "منطقه ۲"),
            listOf(operation(cableId, start = 0, end = 10)),
        )
        assertThat(secondWorkdayId).isNotEqualTo(workdayId)
        assertThat(db.workdayDao().getAll()).hasSize(2)

        val cableTypes = references().getAllCableTypes()
        render(
            ReportSpecBuilder.daily(detail, cableTypes),
            "daily-workflow.pdf",
        )
        render(
            ReportSpecBuilder.projectOperations(
                workdays = listOf(detail),
                project = Project(name = detail.projectName, employer = detail.employer, supervisor = detail.supervisor),
                cableTypes = cableTypes,
                range = DateRange(day, day),
            ),
            "project-workflow.pdf",
        )
        Unit
    }

    @Test
    fun expenseWorkflow_partialApprovalRejectionAndIndependentFinancialPdfs() = runBlocking {
        val projectId = projects().save(Project(name = "پروژه ب"))
        val cableId = db.cableTypeDao().getByCoreCount(12)!!.id
        val day = 20_701L
        workdays().save(
            Workday(projectId = projectId, dateEpochDay = day),
            listOf(operation(cableId, start = 0, end = 300)),
        )

        val repository = financials()
        repeat(4) { index ->
            repository.saveReceipt(
                PettyCashReceipt(
                    id = 0L,
                    dateEpochDay = day + index,
                    amountToman = 10_000_000L,
                    description = "تنخواه ${index + 1}",
                ),
            )
        }
        val firstExpenseId = repository.saveExpense(
            FinancialExpense(0L, day + 1, 23_000_000L, "فاکتور اصلی"),
        )
        val rejectedExpenseId = repository.saveExpense(
            FinancialExpense(0L, day + 2, 3_000_000L, "فاکتور مردود"),
        )
        val caseId = repository.submitExpenses(listOf(rejectedExpenseId, firstExpenseId))
        repository.decideExpense(caseId, firstExpenseId, SubmissionDecision.APPROVED, 20_000_000L)
        repository.decideExpense(caseId, rejectedExpenseId, SubmissionDecision.REJECTED)

        val position = repository.observePosition().first()
        assertThat(position.totalReceivedToman).isEqualTo(40_000_000L)
        assertThat(position.totalApprovedExpensesToman).isEqualTo(20_000_000L)
        assertThat(position.cashboxBalanceToman).isEqualTo(20_000_000L)
        assertThat(repository.observeSubmissionCases().first().single().status.name).isEqualTo("CLOSED")

        val compatibility = expenses()
        val range = DateRange(day - 1, day + 3)
        val allWorkdays = workdays().getAllWorkdaysWithOperations()
        val allExpenses = compatibility.getAllExpenses()
        val payments = compatibility.getAllCompanyPayments()
        val report = PeriodAggregator.build(
            range = range,
            workdays = allWorkdays,
            expenses = allExpenses,
            companyPayments = payments,
            cableTypes = references().getAllCableTypes(),
        )
        assertThat(report.totalLengthMeters).isEqualTo(300)
        assertThat(report.totalExpensesToman).isEqualTo(20_000_000L)
        assertThat(report.receivedToman).isEqualTo(40_000_000L)
        assertThat(report.outstandingToman).isEqualTo(20_000_000L)
        render(ReportSpecBuilder.period(report), "period-workflow.pdf")

        val rows = allExpenses.map { expense -> ExpenseReportRow(expense) }
        render(ReportSpecBuilder.expenses(rows, range, payments), "expenses-workflow.pdf")
        render(ReportSpecBuilder.expensesExecutiveSummary(rows, payments, range), "financial-summary-workflow.pdf")
        Unit
    }

    @Test
    fun batchCompanyDecisionsAreAtomicAcrossSubmissionCases() = runBlocking {
        val repository = financials()
        val firstId = repository.saveExpense(FinancialExpense(0L, 20_710L, 900_000L, "فاکتور اول"))
        val secondId = repository.saveExpense(FinancialExpense(0L, 20_711L, 700_000L, "فاکتور دوم"))
        val thirdId = repository.saveExpense(FinancialExpense(0L, 20_712L, 500_000L, "فاکتور سوم"))
        val firstCase = repository.submitExpenses(listOf(firstId, secondId))
        val secondCase = repository.submitExpenses(listOf(thirdId))

        // A stale/invalid row must roll back the whole batch, including the valid first decision.
        val failedBatch = runCatching {
            repository.decideExpenses(
                listOf(
                    ExpenseDecisionRequest(firstCase, firstId, SubmissionDecision.APPROVED),
                    ExpenseDecisionRequest(999_999L, secondId, SubmissionDecision.REJECTED),
                ),
            )
        }
        assertThat(failedBatch.isFailure).isTrue()
        assertThat(repository.observeExpenses().first().map { it.status.name })
            .containsExactly("SUBMITTED", "SUBMITTED", "SUBMITTED")

        repository.decideExpenses(
            listOf(
                ExpenseDecisionRequest(firstCase, firstId, SubmissionDecision.APPROVED, 600_000L),
                ExpenseDecisionRequest(firstCase, secondId, SubmissionDecision.REJECTED),
                ExpenseDecisionRequest(secondCase, thirdId, SubmissionDecision.APPROVED),
            ),
        )

        val finalExpenses = repository.observeExpenses().first().associateBy { it.id }
        assertThat(finalExpenses[firstId]!!.amountToman).isEqualTo(600_000L)
        assertThat(finalExpenses[firstId]!!.status.name).isEqualTo("APPROVED")
        assertThat(finalExpenses[secondId]!!.status.name).isEqualTo("REJECTED")
        assertThat(finalExpenses[thirdId]!!.status.name).isEqualTo("APPROVED")
        assertThat(repository.observeSubmissionCases().first().map { it.status.name })
            .containsExactly("CLOSED", "CLOSED")
        Unit
    }

    @Test
    fun backupWorkflow_previewRestoreAndIntegrity() = runBlocking {
        // Keep this instrumentation test deliberately small: one row is enough
        // to verify backup serialization, preview, replace-restore and checksum.
        projects().save(Project(name = "پروژه اصلی"))

        val backupManager = manager()
        val backupFile = backupManager.createBackup()
        assertThat(backupFile.name).endsWith(AppInfo.BACKUP_FILE_EXTENSION)

        val backupText = backupFile.readText()
        val decoded = BackupCodec.decode(backupText)
        assertThat(decoded).isInstanceOf(BackupReadResult.Success::class.java)
        val payload = (decoded as BackupReadResult.Success).payload
        assertThat(payload.formatVersion).isEqualTo(BackupCodec.FORMAT_VERSION)
        assertThat(BackupMapper.validate(payload)).isEmpty()

        val countsBeforePreview = backups().counts()
        val preview = backupManager.inspect(backupText, RestoreStrategy.REPLACE)
        assertThat(preview.preview.formatSupported).isTrue()
        assertThat(preview.preview.willReplaceExistingData).isTrue()
        assertThat(preview.warnings).isEmpty()
        assertThat(preview.preview.incoming.projects).isEqualTo(1)
        assertThat(backups().counts()).isEqualTo(countsBeforePreview)

        projects().save(Project(name = "پروژه اضافی"))
        assertThat(backups().counts().projects).isEqualTo(2)

        val outcome = backupManager.restore(backupText, RestoreStrategy.REPLACE)
        assertThat(outcome.strategy).isEqualTo(RestoreStrategy.REPLACE)
        assertThat(outcome.safetySnapshotFile).isNull()
        assertThat(backups().counts().projects).isEqualTo(1)
        assertThat(db.projectDao().getAll().map { it.name }).containsExactly("پروژه اصلی")
        assertThat(File(context.filesDir, "backups").listFiles().orEmpty()).hasLength(1)

        // A checksum mismatch must be rejected without mutating restored data.
        val checksum = Regex("\\\"sha256\\\":\\\"([0-9a-f]{64})\\\"").find(backupText)!!
        val original = checksum.groupValues[1]
        val changed = (if (original.first() == '0') '1' else '0') + original.drop(1)
        val tampered = backupText.replaceRange(
            checksum.range,
            "\\\"sha256\\\":\\\"$changed\\\"",
        )
        assertThat(runCatching {
            backupManager.inspect(tampered, RestoreStrategy.ADD_ONLY)
        }.exceptionOrNull()).isInstanceOf(BackupException.InvalidFile::class.java)
        assertThat(backups().counts().projects).isEqualTo(1)
    }

}
