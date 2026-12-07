package ir.hoboho.shooting.data

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import ir.hoboho.shooting.di.Migrations
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the normalized finance tables and the absence of receipt-to-expense coupling. */
@RunWith(AndroidJUnit4::class)
class FinancialSchemaMigrationTest {

    @Test
    fun migration7to8_createsIndependentFinanceAndSubmissionTables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "finance-schema-migration-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) = Unit
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build(),
        )
        try {
            val db = helper.writableDatabase
            Migrations.MIGRATION_7_8.migrate(db)

            val tables = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
            assertThat(tables).containsAtLeast(
                "petty_cash_receipts",
                "financial_expenses",
                "expense_submission_cases",
                "expense_submission_items",
                "expense_submission_attempts",
            )

            val expenseColumns = mutableSetOf<String>()
            db.query("PRAGMA table_info(financial_expenses)").use { cursor ->
                while (cursor.moveToNext()) expenseColumns += cursor.getString(1)
            }
            assertThat(expenseColumns).containsAtLeast("dateEpochDay", "amountToman", "description", "status")
            assertThat(expenseColumns).containsNoneOf("categoryId", "projectId", "workdayId", "receiptReference")

            val expenseForeignKeys = mutableSetOf<String>()
            db.query("PRAGMA foreign_key_list(financial_expenses)").use { cursor ->
                while (cursor.moveToNext()) expenseForeignKeys += cursor.getString(2)
            }
            assertThat(expenseForeignKeys).isEmpty()
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }
    @Test
    fun migration8to9DropsLegacyFinanceTablesAndKeepsNewSchema() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "finance-cleanup-migration-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
                .callback(object : SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE expense_categories (id INTEGER PRIMARY KEY NOT NULL, name TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE expenses (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE company_payments (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE cash_ledger (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE petty_cash_receipts (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE financial_expenses (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE expense_submission_cases (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE expense_submission_items (id INTEGER PRIMARY KEY NOT NULL)")
                        db.execSQL("CREATE TABLE expense_submission_attempts (id INTEGER PRIMARY KEY NOT NULL)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                }).build(),
        )
        try {
            val db = helper.writableDatabase
            Migrations.MIGRATION_8_9.migrate(db)
            val tables = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
                while (cursor.moveToNext()) tables += cursor.getString(0)
            }
            assertThat(tables).containsNoneOf(
                "expense_categories", "expenses", "company_payments", "cash_ledger", "settlements",
            )
            assertThat(tables).containsAtLeast(
                "petty_cash_receipts", "financial_expenses", "expense_submission_cases",
                "expense_submission_items", "expense_submission_attempts",
            )
        } finally {
            helper.close()
            context.deleteDatabase(name)
        }
    }


}
