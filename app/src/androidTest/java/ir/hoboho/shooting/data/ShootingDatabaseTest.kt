package ir.hoboho.shooting.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import ir.hoboho.shooting.core.backup.BackupCodec
import ir.hoboho.shooting.core.backup.BackupMapper
import ir.hoboho.shooting.core.backup.BackupReadResult
import ir.hoboho.shooting.core.common.Clock
import ir.hoboho.shooting.data.local.ShootingDatabase
import ir.hoboho.shooting.data.repository.BackupRepositoryImpl
import ir.hoboho.shooting.data.repository.FinancialRepositoryImpl
import ir.hoboho.shooting.data.repository.ProjectRepositoryImpl
import ir.hoboho.shooting.data.repository.WorkdayRepositoryImpl
import ir.hoboho.shooting.di.SeedCallback
import ir.hoboho.shooting.domain.backup.RestoreStrategy
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.domain.model.PointType
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.Workday
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShootingDatabaseTest {

    private lateinit var db: ShootingDatabase
    private val clock = object : Clock { override fun nowEpochMilli() = 1_700_000_000_000L }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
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

    private fun backups() = BackupRepositoryImpl(
        db,
        db.projectDao(),
        db.workdayDao(),
        db.operationDao(),
        db.cableTypeDao(),
        db.appSettingDao(),
        db.pettyCashReceiptDao(),
        db.financialExpenseDao(),
        db.expenseSubmissionDao(),
    )

    @Test
    fun seedInstallsOnlyNonFinancialReferenceData() = runBlocking {
        assertThat(db.cableTypeDao().getAll().map { it.coreCount })
            .containsExactly(2, 4, 6, 12, 24, 36, 48, 72, 96, 144, 288).inOrder()
        assertThat(db.openHelper.writableDatabase.query(
            "SELECT name FROM sqlite_master WHERE type='table' AND name LIKE '%expense%'",
        ).use { cursor -> cursor.count }).isEqualTo(4)
    }

    @Test
    fun workdaySaveRecomputesAbsoluteLengthsAndTotal() = runBlocking {
        val projectId = projects().save(Project(name = "پروژه الف", workArea = "منطقه ۱"))
        val cableId = db.cableTypeDao().getByCoreCount(24)!!.id
        val id = workdays().save(
            Workday(projectId = projectId, dateEpochDay = 20_000L, workerCount = 3),
            listOf(
                ShootingOperation(
                    startType = PointType.ODC, startCode = "A1", startMeter = 980,
                    endType = PointType.FAT, endCode = "B2", endMeter = 120,
                    cableTypeId = cableId,
                ),
                ShootingOperation(
                    startType = PointType.HANDHOLE, startCode = "H1", startMeter = 0,
                    endType = PointType.MANHOLE, endCode = "M1", endMeter = 500,
                    cableTypeId = cableId,
                ),
            ),
        )
        val detail = db.workdayDao().getDetail(id)!!
        assertThat(detail.operations.map { it.lengthMeters }).containsExactly(860, 500).inOrder()
        assertThat(detail.workday.totalLengthMeters).isEqualTo(1360)
    }

    @Test
    fun submissionWorkflowUsesAggregateCashboxAndClosesOnlyWhenAllInvoicesDecided() = runBlocking {
        val repository = financials()
        repeat(4) { index ->
            repository.saveReceipt(
                PettyCashReceipt(
                    id = 0L,
                    dateEpochDay = 20_000L + index,
                    amountToman = 10_000_000L,
                    description = "تنخواه ${index + 1}",
                ),
            )
        }
        val firstId = repository.saveExpense(
            FinancialExpense(0L, 20_010L, 23_000_000L, "فاکتور اول"),
        )
        val secondId = repository.saveExpense(
            FinancialExpense(0L, 20_011L, 3_000_000L, "فاکتور دوم"),
        )
        val caseId = repository.submitExpenses(listOf(secondId, firstId))

        assertThat(repository.observePosition().first().cashboxBalanceToman).isEqualTo(40_000_000L)
        assertThat(repository.observeExpenses().first().map { it.status })
            .containsExactly(ExpenseDecisionStatus.SUBMITTED, ExpenseDecisionStatus.SUBMITTED).inOrder()

        repository.decideExpense(caseId, firstId, SubmissionDecision.APPROVED, 20_000_000L)
        assertThat(repository.observeSubmissionCases().first().single().status.name).isEqualTo("OPEN")
        repository.decideExpense(caseId, secondId, SubmissionDecision.REJECTED)

        val position = repository.observePosition().first()
        assertThat(position.totalReceivedToman).isEqualTo(40_000_000L)
        assertThat(position.totalApprovedExpensesToman).isEqualTo(20_000_000L)
        assertThat(position.cashboxBalanceToman).isEqualTo(20_000_000L)
        assertThat(repository.observeSubmissionCases().first().single().status.name).isEqualTo("CLOSED")
        assertThat(repository.getSubmissionHistory(firstId)).hasSize(1)

        val editedRejected = repository.observeExpenses().first().single { it.id == secondId }
            .copy(amountToman = 2_500_000L, description = "فاکتور اصلاح‌شده")
        repository.saveExpense(editedRejected)
        assertThat(repository.observeExpenses().first().single { it.id == secondId }.status)
            .isEqualTo(ExpenseDecisionStatus.READY_TO_SUBMIT)
        val retryCase = repository.submitExpenses(listOf(secondId))
        repository.decideExpense(retryCase, secondId, SubmissionDecision.REJECTED)
        assertThat(repository.getSubmissionHistory(secondId)).hasSize(2)
    }

    @Test
    fun backupRestoreResetsExpensesForNewSubmissionWorkflow() = runBlocking {
        val repository = financials()
        repository.saveReceipt(PettyCashReceipt(0L, 20_000L, 5_000_000L, "پیش‌پرداخت"))
        val expenseId = repository.saveExpense(FinancialExpense(0L, 20_001L, 2_000_000L, "فاکتور"))
        val caseId = repository.submitExpenses(listOf(expenseId))
        repository.decideExpense(caseId, expenseId, SubmissionDecision.APPROVED)

        val source = backups().snapshot()
        val payload = BackupMapper.toPayload(source, "3.0.0", 3000, clock.nowEpochMilli())
        val decoded = BackupCodec.decode(BackupCodec.encode(payload)) as BackupReadResult.Success
        assertThat(BackupMapper.validate(decoded.payload)).isEmpty()
        val incoming = BackupMapper.toData(decoded.payload)

        backups().restore(incoming, RestoreStrategy.ADD_ONLY)
        backups().restore(incoming, RestoreStrategy.MERGE)
        assertThat(financials().observeExpenses().first()).hasSize(1)
        assertThat(financials().observeReceipts().first()).hasSize(1)
        assertThat(financials().observeExpenses().first().single().status)
            .isEqualTo(ExpenseDecisionStatus.READY_TO_SUBMIT)
        assertThat(financials().observeSubmissionCases().first()).isEmpty()

        backups().restore(incoming, RestoreStrategy.REPLACE)
        val restored = backups().snapshot()
        assertThat(restored.financialExpenses).hasSize(1)
        assertThat(restored.pettyCashReceipts).hasSize(1)
        assertThat(restored.submissionCases).isEmpty()
        assertThat(restored.submissionAttempts).isEmpty()
        assertThat(restored.financialExpenses.single().status).isEqualTo(ExpenseDecisionStatus.READY_TO_SUBMIT)
    }
}
