@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package ir.hoboho.shooting.feature.expenses

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ir.hoboho.shooting.R
import ir.hoboho.shooting.core.date.JalaliCalendar
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.ui.components.ShootingButton
import ir.hoboho.shooting.ui.components.SectionCard
import ir.hoboho.shooting.ui.components.StatRow
import ir.hoboho.shooting.ui.components.JalaliDatePickerDialog

private enum class FinancialFormKind { RECEIPT, EXPENSE }
private data class FinancialFormDraft(
    val kind: FinancialFormKind,
    val id: Long = 0L,
    val dateEpochDay: Long = JalaliCalendar.todayEpochDay(),
    val amount: String = "",
    val description: String = "",
    val invoiceNumber: String = "",
)
private data class FinancialDeleteDraft(val kind: FinancialFormKind, val id: Long)
private data class FinancialDecisionDraft(
    val caseId: Long,
    val expenseId: Long,
    val amount: String,
)

@Composable
fun FinancialScreen(viewModel: FinancialViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var form by remember { mutableStateOf<FinancialFormDraft?>(null) }
    var deleteDraft by remember { mutableStateOf<FinancialDeleteDraft?>(null) }
    var decisionDraft by remember { mutableStateOf<FinancialDecisionDraft?>(null) }
    var datePickerFor by remember { mutableStateOf<FinancialFormKind?>(null) }
    var selectedExpenseIds by remember { mutableStateOf(setOf<Long>()) }
    var approvedExpensesExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(state.message, state.actionSucceeded) {
        if (state.actionSucceeded) {
            form = null
            decisionDraft = null
            selectedExpenseIds = emptySet()
        }
        state.message?.let { snackbar.showSnackbar(it) }
        viewModel.consumeMessage()
    }

    val currency = state.currencyUnit
    val readyExpenses = state.expenses.filter {
        it.status == ExpenseDecisionStatus.READY_TO_SUBMIT ||
            it.status == ExpenseDecisionStatus.REJECTED
    }
    val approvedExpenses = state.expenses.filter { it.status == ExpenseDecisionStatus.APPROVED }

    if (form != null) {
        val current = form!!
        AlertDialog(
            onDismissRequest = { if (!state.saving) form = null },
            title = {
                Text(
                    when (current.kind) {
                        FinancialFormKind.RECEIPT -> if (current.id == 0L) "ثبت تنخواه دریافتی" else "ویرایش تنخواه دریافتی"
                        FinancialFormKind.EXPENSE -> if (current.id == 0L) "ثبت هزینه" else "ویرایش هزینه"
                    },
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    TextButton(onClick = { datePickerFor = current.kind }) {
                        Text("تاریخ: ${DateFormatter.format(current.dateEpochDay)}")
                    }
                    OutlinedTextField(
                        value = current.amount,
                        onValueChange = { form = current.copy(amount = it) },
                        label = { Text("مبلغ") },
                        suffix = { Text(currency.label) },
                        singleLine = true,
                    )
                    if (current.kind == FinancialFormKind.EXPENSE) {
                        OutlinedTextField(
                            value = current.invoiceNumber,
                            onValueChange = { form = current.copy(invoiceNumber = it) },
                            label = { Text("شماره فاکتور") },
                            singleLine = true,
                        )
                    }
                    OutlinedTextField(
                        value = current.description,
                        onValueChange = { form = current.copy(description = it) },
                        label = {
                            Text(
                                if (current.kind == FinancialFormKind.RECEIPT) "توضیحات" else "شرح هزینه یا فاکتور",
                            )
                        },
                        minLines = 2,
                        maxLines = 4,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !state.saving, onClick = {
                    when (current.kind) {
                        FinancialFormKind.RECEIPT -> viewModel.saveReceipt(
                            current.id, current.dateEpochDay, current.amount, current.description,
                        )
                        FinancialFormKind.EXPENSE -> viewModel.saveExpense(
                            current.id, current.dateEpochDay, current.amount, current.description, current.invoiceNumber,
                        )
                    }
                }) { Text("ذخیره") }
            },
            dismissButton = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (current.id > 0L) {
                        TextButton(enabled = !state.saving, onClick = {
                            deleteDraft = FinancialDeleteDraft(current.kind, current.id)
                        }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
                    }
                    TextButton(enabled = !state.saving, onClick = { form = null }) { Text("انصراف") }
                }
            },
        )
    }

    if (datePickerFor != null && form != null) {
        JalaliDatePickerDialog(
            initialEpochDay = form!!.dateEpochDay,
            onDismiss = { datePickerFor = null },
            onDateSelected = { selected ->
                form = form!!.copy(dateEpochDay = selected)
                datePickerFor = null
            },
        )
    }

    if (deleteDraft != null) {
        AlertDialog(
            onDismissRequest = { deleteDraft = null },
            title = { Text("حذف رکورد") },
            text = { Text("این رکورد برای همیشه حذف شود؟") },
            confirmButton = {
                TextButton(enabled = !state.saving, onClick = {
                    val pending = deleteDraft!!
                    when (pending.kind) {
                        FinancialFormKind.RECEIPT -> viewModel.deleteReceipt(pending.id)
                        FinancialFormKind.EXPENSE -> viewModel.deleteExpense(pending.id)
                    }
                    deleteDraft = null
                }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteDraft = null }) { Text("انصراف") }
            },
        )
    }

    if (decisionDraft != null) {
        val current = decisionDraft!!
        AlertDialog(
            onDismissRequest = { decisionDraft = null },
            title = { Text("تأیید هزینه") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("برای تأیید جزئی، مبلغ تأییدشده را وارد کنید. برای تأیید کامل، مبلغ فعلی را نگه دارید.")
                    OutlinedTextField(
                        value = current.amount,
                        onValueChange = { decisionDraft = current.copy(amount = it) },
                        label = { Text("مبلغ تأییدشده") },
                        suffix = { Text(currency.label) },
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !state.saving, onClick = {
                    viewModel.decideExpense(
                        current.caseId, current.expenseId, SubmissionDecision.APPROVED, current.amount,
                    )
                }) { Text("تأیید") }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = !state.saving, onClick = {
                        viewModel.decideExpense(current.caseId, current.expenseId, SubmissionDecision.REJECTED)
                    }) { Text("رد", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { decisionDraft = null }) { Text("انصراف") }
                }
            },
        )
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text(stringResource(R.string.nav_expenses)) }) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 18.dp, end = 18.dp, top = 12.dp, bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SectionCard(title = "وضعیت صندوق تنخواه", icon = Icons.Filled.AccountBalanceWallet) {
                    StatRow("مجموع تنخواه دریافتی", NumberFormatter.formatMoney(state.position.totalReceivedToman, currency))
                    StatRow("هزینه‌های تأییدشده", NumberFormatter.formatMoney(state.position.totalApprovedExpensesToman, currency))
                    StatRow("مانده صندوق", NumberFormatter.formatMoney(state.position.cashboxBalanceToman, currency), emphasised = true)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ShootingButton(
                        text = "ثبت تنخواه",
                        onClick = { form = FinancialFormDraft(FinancialFormKind.RECEIPT) },
                        icon = Icons.Filled.Add,
                        modifier = Modifier.weight(1f),
                    )
                    ShootingButton(
                        text = "ثبت هزینه",
                        onClick = { form = FinancialFormDraft(FinancialFormKind.EXPENSE) },
                        icon = Icons.Filled.Add,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            item {
                SectionCard(title = "تنخواه‌های دریافتی", icon = Icons.Filled.AccountBalanceWallet) {
                    if (state.receipts.isEmpty()) {
                        Text("هنوز تنخواهی ثبت نشده است.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        state.receipts.forEach { receipt ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable {
                                    form = FinancialFormDraft(
                                        FinancialFormKind.RECEIPT,
                                        receipt.id,
                                        receipt.dateEpochDay,
                                        NumberFormatter.amountInputValue(receipt.amountToman, currency).orEmpty(),
                                        receipt.description,
                                    )
                                }.padding(vertical = 9.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(DateFormatter.format(receipt.dateEpochDay), style = MaterialTheme.typography.bodyMedium)
                                    Text(receipt.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(NumberFormatter.formatMoney(receipt.amountToman, currency), style = MaterialTheme.typography.titleSmall)
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
            item {
                SectionCard(title = "هزینه‌های آماده ارسال", icon = Icons.Filled.ReceiptLong) {
                    if (readyExpenses.isEmpty()) {
                        Text("هزینه آماده ارسالی وجود ندارد.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        readyExpenses.forEach { expense ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = expense.id in selectedExpenseIds,
                                    onCheckedChange = { checked ->
                                        selectedExpenseIds = if (checked) selectedExpenseIds + expense.id
                                        else selectedExpenseIds - expense.id
                                    },
                                )
                                Column(
                                    modifier = Modifier.weight(1f).clickable {
                                        form = FinancialFormDraft(
                                            FinancialFormKind.EXPENSE,
                                            expense.id,
                                            expense.dateEpochDay,
                                            NumberFormatter.amountInputValue(expense.amountToman, currency).orEmpty(),
                                            expense.description,
                                            expense.invoiceNumber,
                                        )
                                    },
                                ) {
                                    Text(DateFormatter.format(expense.dateEpochDay), style = MaterialTheme.typography.bodyMedium)
                                    Text(expense.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (expense.invoiceNumber.isNotBlank()) {
                                        Text("شماره فاکتور: ${expense.invoiceNumber}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Text(expense.status.toPersianStatus(), style = MaterialTheme.typography.labelSmall)
                                }
                                Text(NumberFormatter.formatMoney(expense.amountToman, currency), style = MaterialTheme.typography.titleSmall)
                            }
                            HorizontalDivider()
                        }
                    }
                    if (selectedExpenseIds.isNotEmpty()) {
                        ShootingButton(
                            text = "ارسال ${selectedExpenseIds.size} فاکتور برای شرکت",
                            onClick = { viewModel.submitExpenses(selectedExpenseIds.toList()) },
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
            }
            if (approvedExpenses.isNotEmpty()) {
                item {
                    SectionCard(title = "هزینه‌های تأییدشده", icon = Icons.Filled.ReceiptLong) {
                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "تعداد ${NumberFormatter.formatInteger(approvedExpenses.size)} فاکتور",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TextButton(onClick = { approvedExpensesExpanded = !approvedExpensesExpanded }) {
                                Text(if (approvedExpensesExpanded) "بستن" else "نمایش")
                            }
                        }
                        if (approvedExpensesExpanded) {
                            approvedExpenses.forEach { expense ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        form = FinancialFormDraft(
                                            FinancialFormKind.EXPENSE,
                                            expense.id,
                                            expense.dateEpochDay,
                                            NumberFormatter.amountInputValue(expense.amountToman, currency).orEmpty(),
                                            expense.description,
                                            expense.invoiceNumber,
                                        )
                                    }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(DateFormatter.format(expense.dateEpochDay), style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            expense.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (expense.invoiceNumber.isNotBlank()) {
                                            Text("شماره فاکتور: ${expense.invoiceNumber}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        Text(expense.status.toPersianStatus(), style = MaterialTheme.typography.labelSmall)
                                    }
                                    Text(NumberFormatter.formatMoney(expense.amountToman, currency), style = MaterialTheme.typography.titleSmall)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
            item {
                ExpenseApprovalPanel(
                    state = state,
                    viewModel = viewModel,
                    onReview = { caseId, expense ->
                        decisionDraft = FinancialDecisionDraft(
                            caseId = caseId,
                            expenseId = expense.id,
                            amount = NumberFormatter.amountInputValue(expense.amountToman, currency).orEmpty(),
                        )
                    },
                )
            }
            item {
                SectionCard(title = "پرونده‌های ارسال به شرکت", icon = Icons.Filled.ReceiptLong) {
                    if (state.submissionCases.isEmpty()) {
                        Text("هنوز پرونده ارسالی ثبت نشده است.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        state.submissionCases.forEach { submission ->
                            Text(
                                "پرونده #${submission.id} — ${if (submission.status == SubmissionCaseStatus.OPEN) "در انتظار تعیین تکلیف" else "بسته‌شده"}",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            submission.expenseIds.forEach { expenseId ->
                                val expense = state.expenses.firstOrNull { it.id == expenseId }
                                if (expense != null) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, top = 7.dp, bottom = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    ) {
                                        Text(DateFormatter.format(expense.dateEpochDay), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        Text(
                                            expense.description,
                                            modifier = Modifier.weight(1f),
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(NumberFormatter.formatMoney(expense.amountToman, currency), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        Text(expense.status.toPersianStatus(), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                        if (expense.status == ExpenseDecisionStatus.SUBMITTED) {
                                            TextButton(onClick = {
                                                decisionDraft = FinancialDecisionDraft(
                                                    submission.id,
                                                    expense.id,
                                                    NumberFormatter.amountInputValue(expense.amountToman, currency).orEmpty(),
                                                )
                                            }) { Text("نتیجه") }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

private fun ExpenseDecisionStatus.toPersianStatus(): String = when (this) {
    ExpenseDecisionStatus.READY_TO_SUBMIT -> "آماده ارسال"
    ExpenseDecisionStatus.SUBMITTED -> "ارسال‌شده؛ در انتظار پاسخ"
    ExpenseDecisionStatus.APPROVED -> "تأییدشده"
    ExpenseDecisionStatus.REJECTED -> "ردشده؛ قابل ویرایش و ارسال مجدد"
}
