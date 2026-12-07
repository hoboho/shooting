package ir.hoboho.shooting.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * The single local source of truth.
 *
 * **Migration policy:** `fallbackToDestructiveMigration` is deliberately never
 * used. Every future schema change must ship an explicit, additive `Migration`
 * registered in `di/Migrations.kt`; `room.schemaLocation` exports the current
 * JSON schema. Historical schemas and full upgrade validation still need to be
 * recovered and tested. Migrations 1–7 are explicit; no destructive fallback
 * is configured.
 */
@Database(
    entities = [
        ProjectEntity::class,
        WorkdayEntity::class,
        CableTypeEntity::class,
        OperationEntity::class,
        ExpenseCategoryEntity::class,
        ExpenseEntity::class,
        CompanyPaymentEntity::class,
        CashLedgerEntryEntity::class,
        AppSettingEntity::class,
        PettyCashReceiptEntity::class,
        FinancialExpenseEntity::class,
        ExpenseSubmissionCaseEntity::class,
        ExpenseSubmissionItemEntity::class,
        ExpenseSubmissionAttemptEntity::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class ShootingDatabase : RoomDatabase() {

    abstract fun projectDao(): ProjectDao
    abstract fun workdayDao(): WorkdayDao
    abstract fun cableTypeDao(): CableTypeDao
    abstract fun operationDao(): OperationDao
    abstract fun expenseCategoryDao(): ExpenseCategoryDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun companyPaymentDao(): CompanyPaymentDao
    abstract fun cashLedgerDao(): CashLedgerDao
    abstract fun appSettingDao(): AppSettingDao
    abstract fun pettyCashReceiptDao(): PettyCashReceiptDao
    abstract fun financialExpenseDao(): FinancialExpenseDao
    abstract fun expenseSubmissionDao(): ExpenseSubmissionDao

    companion object {
        const val NAME = "shooting.db"
    }
}
