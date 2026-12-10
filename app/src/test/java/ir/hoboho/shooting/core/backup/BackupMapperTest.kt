package ir.hoboho.shooting.core.backup

import ir.hoboho.shooting.domain.model.AppSettings
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.ThemeMode
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BackupMapperTest {

    private fun sampleData() = BackupData(
        settings = AppSettings(
            themeMode = ThemeMode.DARK, defaultProjectId = 1L, lastBackupEpochMilli = 42L,
            operatorName = "اپراتور آزمون", currencyUnit = CurrencyUnit.RIAL,
        ),
        projects = listOf(Project(1L, "p1", "پروژه الف", "منطقه", "کارفرما", "سرپرست", "شرح", true, 10L, 20L)),
        workdays = listOf(Workday(1L, "w1", 1L, "پروژه الف", 20_759L, "منطقه", "کارفرما",
            "سرپرست", 3, "یادداشت", emptyList(), 800, 10L, 20L)),
        operations = listOf(ShootingOperation(1L, "o1", 1L,
            startMeter = 900, endMeter = 100, cableTypeId = 1L,
            startCode = "ODC-1", endCode = "FAT-2", lengthMeters = 800, createdAt = 10L, updatedAt = 20L)),
        cableTypes = listOf(CableType(1L, 24, "۲۴ کور", true, 2)),
        pettyCashReceipts = listOf(
            PettyCashReceipt(1L, 20_750L, 2_000_000L, "تنخواه ماهانه", "r1", 10L, 20L),
        ),
        financialExpenses = listOf(
            FinancialExpense(
                1L, 20_759L, 1_000_000L, "بنزین", ExpenseDecisionStatus.APPROVED,
                "e1", 10L, 20L, "INV-001",
            ),
        ),
        cashLedger = emptyList(),
    )

    @Test
    fun domainToPayloadAndBack_preservesEverything() {
        val payload = BackupMapper.toPayload(sampleData(), "1.0.0", 1, 1_700_000_000_000L)
        assertEquals("p1", payload.projects.single().uuid)
        assertEquals("p1", payload.workdays.single().projectUuid)
        assertEquals("w1", payload.operations.single().workdayUuid)
        assertTrue(payload.settlements.isEmpty())
        assertEquals(1, payload.pettyCashReceipts.size)
        assertEquals(1, payload.financialExpenses.size)
        assertEquals(24, payload.operations.single().cableTypeCoreCount)
        assertEquals("DARK", payload.settings.themeMode)
        assertEquals("اپراتور آزمون", payload.settings.operatorName)
        assertEquals("RIAL", payload.settings.currencyUnit)

        val restored = BackupMapper.toData(payload)
        assertEquals(1, restored.projects.size)
        assertEquals("پروژه الف", restored.workdays.single().projectName)
        assertEquals(1L, restored.operations.single().workdayId)
        assertEquals(1L, restored.operations.single().cableTypeId)
        assertEquals(800, restored.operations.single().lengthMeters)
        assertEquals(1_000_000L, restored.financialExpenses.single().amountToman)
        assertEquals("INV-001", restored.financialExpenses.single().invoiceNumber)
        assertEquals(ExpenseDecisionStatus.READY_TO_SUBMIT, restored.financialExpenses.single().status)
        assertTrue(restored.submissionCases.isEmpty())
        assertTrue(restored.submissionAttempts.isEmpty())
        assertEquals(2_000_000L, restored.pettyCashReceipts.single().amountToman)
        assertEquals(ThemeMode.DARK, restored.settings.themeMode)
        assertEquals(1L, restored.settings.defaultProjectId)
        assertEquals(42L, restored.settings.lastBackupEpochMilli)
        assertEquals("اپراتور آزمون", restored.settings.operatorName)
        assertEquals(CurrencyUnit.RIAL, restored.settings.currencyUnit)
    }

    @Test
    fun codecAndMapper_roundTripTogether() {
        val payload = BackupMapper.toPayload(sampleData(), "1.0.0", 1, 1L)
        val decoded = BackupCodec.decode(BackupCodec.encode(payload)) as BackupReadResult.Success
        assertEquals(payload, decoded.payload)
        assertEquals(6, BackupCounts.from(decoded.payload).total)
    }

    @Test
    fun legacyBackupFatCodes_areNormalizedOnlyForPreFixVersions() {
        val legacy = BackupMapper.toPayload(sampleData(), "2.2.2", 2020002, 1L).copy(
            operations = listOf(
                BackupMapper.toPayload(sampleData(), "2.2.2", 2020002, 1L).operations.single().copy(
                    startCode = "60903",
                    endCode = "609036090303",
                ),
            ),
        )
        assertEquals("6090303", BackupMapper.toData(legacy).operations.single().endCode)

        val current = legacy.copy(appVersionName = "2.2.3", appVersionCode = 2020003)
        assertEquals("609036090303", BackupMapper.toData(current).operations.single().endCode)
    }

    @Test
    fun lengthIsRecomputedOnImport_notTrustedFromFile() {
        val payload = BackupMapper.toPayload(sampleData(), "1.0.0", 1, 1L)
            .let { p -> p.copy(operations = p.operations.map { it.copy(lengthMeters = 999) }) }
        val restored = BackupMapper.toData(payload)
        assertEquals(800, restored.operations.single().lengthMeters)
    }

    @Test
    fun validationRejectsBrokenReferencesAndAmounts() {
        val good = BackupMapper.toPayload(sampleData(), "1.0.0", 1, 1L)
        assertTrue(BackupMapper.validate(good).isEmpty())

        assertTrue(BackupMapper.validate(good.copy(financialExpenses = good.financialExpenses.map {
            it.copy(amountToman = 0L)
        })).any { it.contains("مبلغ هزینه") })

        val orphan = good.copy(operations = good.operations.map { it.copy(workdayUuid = "missing") })
        assertTrue(BackupMapper.validate(orphan).any { it.contains("عملیات بدون گزارش") })

        val legacyReceipt = good.copy(
            settlements = listOf(SettlementDto("s3", "e1", 900_000L, 20_762L, "واریز قدیمی", 13L)),
        )
        val restoredLegacy = BackupMapper.toData(legacyReceipt)
        // Expense-return settlements are ignored; the original petty-cash receipt remains intact.
        assertEquals(1, restoredLegacy.pettyCashReceipts.size)
        assertEquals(2_000_000L, restoredLegacy.pettyCashReceipts.single().amountToman)
        val invalidLegacyReceipt = legacyReceipt.copy(
            settlements = listOf(SettlementDto("s4", "e1", 0L, 20_762L, "", 13L)),
        )
        assertTrue(BackupMapper.validate(invalidLegacyReceipt).any { it.contains("مبلغ دریافتی قدیمی") })

        val badLength = good.copy(operations = good.operations.map { it.copy(lengthMeters = 1) })
        assertTrue(BackupMapper.validate(badLength).any { it.contains("ناسازگار") })

        assertTrue(BackupMapper.validate(good.copy(formatVersion = 99)).any { it.contains("نسخه قالب") })
    }

    @Test
    fun importRejectsUnresolvableReferenceInsteadOfDroppingRows() {
        val payload = BackupMapper.toPayload(sampleData(), "1.0.0", 1, 1L).copy(
            submissionCases = listOf(
                ExpenseSubmissionCaseDto("case1", 10L, null, "OPEN", listOf("missing-expense")),
            ),
        )
        try {
            BackupMapper.toData(payload)
            fail("expected BackupIntegrityException")
        } catch (expected: BackupIntegrityException) {
            assertTrue(expected.message!!.contains("Unknown submission expense"))
        }
    }
}
