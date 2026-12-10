package ir.hoboho.shooting.di

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** Additive migration; old expenses remain approved to preserve existing receivables. */
object Migrations {
    val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE expenses ADD COLUMN companyApproved INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE expenses SET companyApproved = 1")
        }
    }

    val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS company_payments (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, uuid TEXT NOT NULL, amountToman INTEGER NOT NULL, dateEpochDay INTEGER NOT NULL, receiptReference TEXT NOT NULL, note TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_company_payments_uuid ON company_payments(uuid)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_company_payments_dateEpochDay ON company_payments(dateEpochDay)")
        }
    }

    /**
     * Older editor builds stored ODC + the entered FAT code in one field.
     * Recover the exact user-entered FAT value by removing that injected prefix.
     * Equality is included: an empty FAT input was previously saved as the ODC.
     */
    val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """UPDATE operations
                   SET endCode = substr(endCode, length(startCode) + 1)
                   WHERE startType = 'ODC'
                     AND endType = 'FAT'
                     AND length(startCode) > 0
                     AND substr(endCode, 1, length(startCode)) = startCode""",
            )
        }
    }

    /** Permit multiple independent reports for one project/date (e.g. separate work areas). */
    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP INDEX IF EXISTS index_workdays_projectId_dateEpochDay")
        }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS cash_ledger (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                uuid TEXT NOT NULL, idempotencyKey TEXT NOT NULL, originType TEXT NOT NULL,
                originId INTEGER NOT NULL, amountToman INTEGER NOT NULL, dateEpochDay INTEGER NOT NULL,
                description TEXT NOT NULL, createdAt INTEGER NOT NULL, reversalOfEntryId INTEGER
            )""")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_cash_ledger_idempotencyKey ON cash_ledger(idempotencyKey)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_cash_ledger_originType_originId ON cash_ledger(originType, originId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_cash_ledger_dateEpochDay ON cash_ledger(dateEpochDay)")
            db.execSQL("""INSERT OR IGNORE INTO cash_ledger (uuid,idempotencyKey,originType,originId,amountToman,dateEpochDay,description,createdAt,reversalOfEntryId)
                SELECT lower(hex(randomblob(16))), 'receipt:' || uuid, 'RECEIPT', id, amountToman, dateEpochDay, note, createdAt, NULL FROM company_payments""")
            db.execSQL("""INSERT OR IGNORE INTO cash_ledger (uuid,idempotencyKey,originType,originId,amountToman,dateEpochDay,description,createdAt,reversalOfEntryId)
                SELECT lower(hex(randomblob(16))), 'expense:' || uuid, 'EXPENSE', id, -amountToman, dateEpochDay, description, createdAt, NULL FROM expenses WHERE companyApproved = 1""")
        }
    }

    /** Unify legacy per-expense settlements with company receipts and remove the obsolete table. */
    val MIGRATION_6_7 = object : Migration(6, 7) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("CREATE TEMP TABLE legacy_settlement_receipts AS SELECT amountToman, dateEpochDay, note, createdAt FROM settlements ORDER BY dateEpochDay ASC, id ASC")
            db.execSQL("""INSERT INTO company_payments (uuid, amountToman, dateEpochDay, receiptReference, note, createdAt)
                SELECT lower(hex(randomblob(16))), amountToman, dateEpochDay, '', note, createdAt FROM legacy_settlement_receipts""")
            db.execSQL("""INSERT OR IGNORE INTO cash_ledger
                (uuid, idempotencyKey, originType, originId, amountToman, dateEpochDay, description, createdAt, reversalOfEntryId)
                SELECT lower(hex(randomblob(16))), 'receipt:' || p.uuid, 'RECEIPT', p.id, p.amountToman,
                    p.dateEpochDay, p.note, p.createdAt, NULL
                FROM company_payments p WHERE p.id NOT IN (SELECT originId FROM cash_ledger WHERE originType = 'RECEIPT')""")
            db.execSQL("DROP TABLE legacy_settlement_receipts")
            db.execSQL("DROP TABLE IF EXISTS settlements")
        }
    }


    /**
     * Introduce the normalized finance schema. Legacy finance tables remain
     * temporarily available only while the UI/repositories are switched over;
     * migration 8→9 removes them after the new path is fully wired.
     */
    val MIGRATION_7_8 = object : Migration(7, 8) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("""CREATE TABLE IF NOT EXISTS petty_cash_receipts (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                uuid TEXT NOT NULL,
                dateEpochDay INTEGER NOT NULL,
                amountToman INTEGER NOT NULL,
                description TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )""")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_petty_cash_receipts_uuid ON petty_cash_receipts(uuid)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_petty_cash_receipts_dateEpochDay ON petty_cash_receipts(dateEpochDay)")

            db.execSQL("""CREATE TABLE IF NOT EXISTS financial_expenses (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                uuid TEXT NOT NULL,
                dateEpochDay INTEGER NOT NULL,
                amountToman INTEGER NOT NULL,
                description TEXT NOT NULL,
                status TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )""")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_financial_expenses_uuid ON financial_expenses(uuid)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_expenses_dateEpochDay ON financial_expenses(dateEpochDay)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_financial_expenses_status ON financial_expenses(status)")

            db.execSQL("""CREATE TABLE IF NOT EXISTS expense_submission_cases (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                uuid TEXT NOT NULL,
                createdAt INTEGER NOT NULL,
                closedAt INTEGER,
                status TEXT NOT NULL
            )""")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_expense_submission_cases_uuid ON expense_submission_cases(uuid)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_expense_submission_cases_status ON expense_submission_cases(status)")

            db.execSQL("""CREATE TABLE IF NOT EXISTS expense_submission_items (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                caseId INTEGER NOT NULL,
                expenseId INTEGER NOT NULL,
                createdAt INTEGER NOT NULL,
                FOREIGN KEY(caseId) REFERENCES expense_submission_cases(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(expenseId) REFERENCES financial_expenses(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )""")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_expense_submission_items_caseId ON expense_submission_items(caseId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_expense_submission_items_expenseId ON expense_submission_items(expenseId)")

            db.execSQL("""CREATE TABLE IF NOT EXISTS expense_submission_attempts (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                uuid TEXT NOT NULL,
                caseId INTEGER NOT NULL,
                expenseId INTEGER NOT NULL,
                submittedAt INTEGER NOT NULL,
                decidedAt INTEGER,
                decision TEXT,
                FOREIGN KEY(caseId) REFERENCES expense_submission_cases(id) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(expenseId) REFERENCES financial_expenses(id) ON UPDATE NO ACTION ON DELETE CASCADE
            )""")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_expense_submission_attempts_uuid ON expense_submission_attempts(uuid)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_expense_submission_attempts_caseId ON expense_submission_attempts(caseId)")
            db.execSQL("CREATE INDEX IF NOT EXISTS index_expense_submission_attempts_expenseId ON expense_submission_attempts(expenseId)")
        }
    }


    /** Remove the retired category/expense/payment/ledger tables after the new UI and backup path are active. */
    val MIGRATION_8_9 = object : Migration(8, 9) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("DROP TABLE IF EXISTS cash_ledger")
            db.execSQL("DROP TABLE IF EXISTS expenses")
            db.execSQL("DROP TABLE IF EXISTS company_payments")
            db.execSQL("DROP TABLE IF EXISTS expense_categories")
            db.execSQL("DROP TABLE IF EXISTS settlements")
        }
    }

    /** Add invoice number without changing existing financial records. */
    val MIGRATION_9_10 = object : Migration(9, 10) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE financial_expenses ADD COLUMN invoiceNumber TEXT NOT NULL DEFAULT ''")
        }
    }

    val ALL: Array<Migration> = arrayOf(
        MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
        MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10,
    )
}
