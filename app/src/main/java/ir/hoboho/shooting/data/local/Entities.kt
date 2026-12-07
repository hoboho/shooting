package ir.hoboho.shooting.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** All tables store Gregorian epoch days and integer Toman; no floats, no date strings. */
@Entity(
    tableName = "projects",
    indices = [Index(value = ["uuid"], unique = true), Index(value = ["name"], unique = true)],
)
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String = "",
    val name: String,
    val workArea: String = "",
    val employer: String = "",
    val supervisor: String = "",
    val description: String = "",
    val active: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Entity(
    tableName = "workdays",
    foreignKeys = [
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["projectId"]),
        // Multiple independent daily reports may exist for the same project and date.
    ],
)
data class WorkdayEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String = "",
    val projectId: Long,
    val dateEpochDay: Long,
    val workArea: String = "",
    val employer: String = "",
    val supervisor: String = "",
    val workerCount: Int = 0,
    val notes: String = "",
    /** Cached sum of operation lengths; always recomputed in one transaction. */
    val totalLengthMeters: Int = 0,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Entity(tableName = "cable_types", indices = [Index(value = ["coreCount"], unique = true)])
data class CableTypeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val coreCount: Int,
    val label: String,
    val active: Boolean = true,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "operations",
    foreignKeys = [
        ForeignKey(
            entity = WorkdayEntity::class,
            parentColumns = ["id"],
            childColumns = ["workdayId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = CableTypeEntity::class,
            parentColumns = ["id"],
            childColumns = ["cableTypeId"],
            onDelete = ForeignKey.RESTRICT,
        ),
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["workdayId"]),
        Index(value = ["cableTypeId"]),
    ],
)
data class OperationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String = "",
    val workdayId: Long,
    val startType: String,
    val startCode: String,
    val startMeter: Int,
    val endType: String,
    val endCode: String,
    val endMeter: Int,
    val cableTypeId: Long,
    /** abs(endMeter - startMeter); never entered by the user. */
    val lengthMeters: Int,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Entity(tableName = "expense_categories", indices = [Index(value = ["name"], unique = true)])
data class ExpenseCategoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val active: Boolean = true,
    val sortOrder: Int = 0,
)

@Entity(
    tableName = "expenses",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseCategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoryId"],
            onDelete = ForeignKey.RESTRICT,
        ),
        ForeignKey(
            entity = ProjectEntity::class,
            parentColumns = ["id"],
            childColumns = ["projectId"],
            onDelete = ForeignKey.SET_NULL,
        ),
        ForeignKey(
            entity = WorkdayEntity::class,
            parentColumns = ["id"],
            childColumns = ["workdayId"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["dateEpochDay"]),
        Index(value = ["categoryId"]),
        Index(value = ["projectId"]),
        Index(value = ["workdayId"]),
    ],
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String = "",
    val dateEpochDay: Long,
    val categoryId: Long,
    /** Integer Toman. Never a floating-point value. */
    val amountToman: Long,
    val description: String = "",
    val receiptReference: String = "",
    val projectId: Long? = null,
    val workdayId: Long? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val companyApproved: Boolean = true,
)

@Entity(tableName = "company_payments", indices = [Index(value = ["uuid"], unique = true), Index(value = ["dateEpochDay"])])
data class CompanyPaymentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String = "",
    val amountToman: Long,
    val dateEpochDay: Long,
    val receiptReference: String = "",
    val note: String = "",
    val createdAt: Long = 0L,
)

@Entity(tableName = "app_settings")
data class AppSettingEntity(
    @PrimaryKey val key: String,
    val value: String,
)


/** Immutable cash movement. Positive values increase project cash; negative values decrease it. */
@Entity(tableName = "cash_ledger", indices = [Index(value = ["idempotencyKey"], unique = true), Index(value = ["originType", "originId"]), Index(value = ["dateEpochDay"])])
data class CashLedgerEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val idempotencyKey: String,
    val originType: String,
    val originId: Long,
    val amountToman: Long,
    val dateEpochDay: Long,
    val description: String = "",
    val createdAt: Long,
    val reversalOfEntryId: Long? = null,
)


/**
 * New finance schema. These tables deliberately have no relationship between
 * an expense and a petty-cash receipt; the cashbox is an aggregate account.
 */
@Entity(
    tableName = "petty_cash_receipts",
    indices = [Index(value = ["uuid"], unique = true), Index(value = ["dateEpochDay"])],
)
data class PettyCashReceiptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val dateEpochDay: Long,
    val amountToman: Long,
    val description: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "financial_expenses",
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["dateEpochDay"]),
        Index(value = ["status"]),
    ],
)
class FinancialExpenseEntity {
    @PrimaryKey(autoGenerate = true) var id: Long = 0L
    var uuid: String = ""
    var dateEpochDay: Long = 0L
    var amountToman: Long = 0L
    var description: String = ""
    /** READY_TO_SUBMIT, SUBMITTED, APPROVED or REJECTED. */
    var status: String = "READY_TO_SUBMIT"
    var createdAt: Long = 0L
    var updatedAt: Long = 0L
}

@Entity(
    tableName = "expense_submission_cases",
    indices = [Index(value = ["uuid"], unique = true), Index(value = ["status"])],
)
data class ExpenseSubmissionCaseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val createdAt: Long,
    val closedAt: Long? = null,
    /** OPEN or CLOSED. */
    val status: String,
)

@Entity(
    tableName = "expense_submission_items",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseSubmissionCaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["caseId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = FinancialExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expenseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["caseId"]), Index(value = ["expenseId"])],
)
data class ExpenseSubmissionItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val caseId: Long,
    val expenseId: Long,
    val createdAt: Long,
)

@Entity(
    tableName = "expense_submission_attempts",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseSubmissionCaseEntity::class,
            parentColumns = ["id"],
            childColumns = ["caseId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = FinancialExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expenseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["caseId"]),
        Index(value = ["expenseId"]),
    ],
)
data class ExpenseSubmissionAttemptEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uuid: String,
    val caseId: Long,
    val expenseId: Long,
    val submittedAt: Long,
    val decidedAt: Long? = null,
    /** APPROVED or REJECTED; null while awaiting decision. */
    val decision: String? = null,
)
