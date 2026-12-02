package ir.hoboho.shooting.core.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    private fun sample() = BackupPayload(
        exportedAtEpochMilli = 1_700_000_000_000L,
        settings = SettingsDto(themeMode = "DARK", operatorName = "اپراتور نمونه", currencyUnit = "RIAL"),
        projects = listOf(ProjectDto("p-1", "پروژه \"الف\"", "منطقه ۳\nغرب", "کارفرما",
            "سرپرست", "توضیح", true, 1L, 2L)),
        workdays = listOf(WorkdayDto("w-1", "p-1", 20_759L, "منطقه", "کارفرما",
            "سرپرست", 3, "یادداشت", 800, 1L, 2L)),
        operations = listOf(OperationDto("o-1", "w-1", "ODC", "ODC-1", 900,
            "FAT", "FAT-2", 100, 24, 800, 1L, 2L)),
        cableTypes = listOf(CableTypeDto(24, "۲۴ کور", true, 2)),
        categories = listOf(CategoryDto("سوخت خودرو", true, 0)),
        expenses = listOf(ExpenseDto("e-1", 20_759L, "سوخت خودرو", 1_000_000L,
            "بنزین", "رسید ۱۲", "p-1", "w-1", 1L, 2L)),
        settlements = listOf(SettlementDto("s-1", "e-1", 400_000L, 20_760L, "واریز", 3L)),
    )

    @Test
    fun encodeDecode_roundTripsAllSections() {
        val text = BackupCodec.encode(sample())
        val result = BackupCodec.decode(text)
        assertTrue(result is BackupReadResult.Success)
        val payload = (result as BackupReadResult.Success).payload
        assertEquals(BackupCodec.FORMAT_VERSION, payload.formatVersion)
        assertEquals("DARK", payload.settings.themeMode)
        assertEquals("اپراتور نمونه", payload.settings.operatorName)
        assertEquals("RIAL", payload.settings.currencyUnit)
        assertEquals(1, payload.projects.size)
        assertEquals("پروژه \"الف\"", payload.projects.single().name)
        assertEquals("منطقه ۳\nغرب", payload.projects.single().workArea)
        assertEquals(1, payload.operations.size)
        assertEquals(800, payload.operations.single().lengthMeters)
        assertEquals(1, payload.expenses.size)
        assertEquals(400_000L, payload.settlements.single().amountToman)
    }

    @Test
    fun tamperedPayload_isRejectedByChecksum() {
        val text = BackupCodec.encode(sample()).replace("پروژه \\\"الف\\\"", "پروژه تغییرکرده")
        assertTrue(BackupCodec.decode(text) is BackupReadResult.ChecksumMismatch)
    }

    @Test
    fun legacySettingsWithoutOperatorAndCurrency_defaultSafely() {
        val encoded = BackupCodec.encode(sample())
        val root = SimpleJson.parse(encoded).asObj()!!
        val payload = root.field("payload").asObj()!!
        val settings = payload.field("settings").asObj()!!
        val legacySettings = JsonValue.Obj(settings.values - "operatorName" - "currencyUnit")
        val legacyPayload = JsonValue.Obj(payload.values + ("settings" to legacySettings))
        val legacyRoot = JsonValue.Obj(root.values + mapOf(
            "payload" to legacyPayload,
            "sha256" to JsonValue.Str(BackupCodec.sha256Hex(SimpleJson.stringify(legacyPayload))),
        ))
        val decoded = BackupCodec.decode(SimpleJson.stringify(legacyRoot)) as BackupReadResult.Success
        assertEquals("", decoded.payload.settings.operatorName)
        assertEquals("TOMAN", decoded.payload.settings.currencyUnit)
    }

    @Test
    fun wrongMagicAndMalformedFiles_areRejected() {
        assertTrue(BackupCodec.decode("{\"magic\":\"OTHER\"}") is BackupReadResult.WrongMagic)
        assertTrue(BackupCodec.decode("this is not json") is BackupReadResult.Malformed)
        assertTrue(BackupCodec.decode("{}") is BackupReadResult.WrongMagic)
    }

    @Test
    fun newerFormatVersion_isRejected() {
        val text = BackupCodec.encode(sample().copy(formatVersion = 99))
        assertTrue(BackupCodec.decode(text) is BackupReadResult.UnsupportedVersion)
    }

    @Test
    fun emptyBackup_isValid() {
        val text = BackupCodec.encode(BackupPayload(exportedAtEpochMilli = 0L, settings = SettingsDto()))
        val result = BackupCodec.decode(text)
        assertTrue(result is BackupReadResult.Success)
        assertEquals(0, BackupCounts.from((result as BackupReadResult.Success).payload).total)
    }
    @Test
    fun preservesApprovalAndLedger_andReadsLegacyApprovalDefault() {
        val ledger = CashLedgerDto("l1", "expense:e-1:l1", "EXPENSE", "e-1", -1_000_000L, 20_759L, "", 1L)
        val payload = sample().copy(
            expenses = listOf(sample().expenses.single().copy(companyApproved = false)),
            settlements = emptyList(), cashLedger = listOf(ledger),
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(payload)) as BackupReadResult.Success
        assertEquals(false, decoded.payload.expenses.single().companyApproved)
        assertEquals(listOf(ledger), decoded.payload.cashLedger)

        // Historical v1 files did not contain the approval field.
        val old = BackupCodec.encode(sample().copy(formatVersion = 1))
        val root = SimpleJson.parse(old).asObj()!!
        val node = root.field("payload").asObj()!!
        val oldExpense = node.field("expenses").asArr()!!.values.single().asObj()!!
        val legacyNode = JsonValue.Obj((node.values - "cashLedger") +
            ("expenses" to JsonValue.Arr(listOf(JsonValue.Obj(oldExpense.values - "companyApproved")))))
        val legacyRoot = JsonValue.Obj(root.values + mapOf(
            "payload" to legacyNode,
            "sha256" to JsonValue.Str(BackupCodec.sha256Hex(SimpleJson.stringify(legacyNode))),
        ))
        val legacy = BackupCodec.decode(SimpleJson.stringify(legacyRoot)) as BackupReadResult.Success
        assertTrue(legacy.payload.expenses.single().companyApproved)
        assertEquals(null, BackupMapper.toData(legacy.payload).cashLedger)
    }

}
