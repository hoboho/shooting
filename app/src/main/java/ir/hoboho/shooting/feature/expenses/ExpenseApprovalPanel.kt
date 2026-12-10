package ir.hoboho.shooting.feature.expenses

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.consume
import androidx.compose.ui.unit.dp
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.ui.components.SectionCard

private enum class ExpenseApprovalMode { CHECKLIST, SWIPE }

private data class PendingExpenseApproval(
    val caseId: Long,
    val expense: FinancialExpense,
)

@Composable
fun ExpenseApprovalPanel(
    state: FinancialUiState,
    viewModel: FinancialViewModel,
    onReview: (caseId: Long, expense: FinancialExpense) -> Unit,
) {
    var mode by remember { mutableStateOf(ExpenseApprovalMode.CHECKLIST) }
    var selectedIds by remember { mutableStateOf(emptySet<Long>()) }
    var swipeIndex by remember { mutableIntStateOf(0) }

    val pending = remember(state.submissionCases, state.expenses) {
        state.submissionCases
            .filter { it.status == SubmissionCaseStatus.OPEN }
            .flatMap { submission ->
                submission.expenseIds.mapNotNull { expenseId ->
                    state.expenses.firstOrNull {
                        it.id == expenseId && it.status == ExpenseDecisionStatus.SUBMITTED
                    }?.let { PendingExpenseApproval(submission.id, it) }
                }
            }
    }
    val pendingIds = pending.map { it.expense.id }.toSet()

    LaunchedEffect(pendingIds) {
        selectedIds = selectedIds.intersect(pendingIds)
        swipeIndex = if (pending.isEmpty()) 0 else swipeIndex.coerceIn(0, pending.lastIndex)
    }
    LaunchedEffect(state.actionSucceeded) {
        if (state.actionSucceeded) selectedIds = emptySet()
    }

    SectionCard(title = "تأیید فاکتورهای ارسال‌شده", icon = Icons.Filled.ReceiptLong) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "در انتظار پاسخ: ${NumberFormatter.formatInteger(pending.size)} فاکتور",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                enabled = pending.isNotEmpty(),
                onClick = { mode = ExpenseApprovalMode.CHECKLIST },
            ) {
                Text(
                    "چک‌لیست",
                    color = if (mode == ExpenseApprovalMode.CHECKLIST) {
                        MaterialTheme.colorScheme.primary
                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                enabled = pending.isNotEmpty(),
                onClick = { mode = ExpenseApprovalMode.SWIPE },
            ) {
                Text(
                    "سوایپ",
                    color = if (mode == ExpenseApprovalMode.SWIPE) {
                        MaterialTheme.colorScheme.primary
                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        if (pending.isEmpty()) {
            Text(
                "فاکتور ارسال‌شده‌ای در انتظار تأیید نیست.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return@SectionCard
        }

        when (mode) {
            ExpenseApprovalMode.CHECKLIST -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { selectedIds = pendingIds }) { Text("انتخاب همه") }
                    TextButton(onClick = { selectedIds = emptySet() }) { Text("پاک‌کردن انتخاب") }
                }

                state.submissionCases
                    .filter { it.status == SubmissionCaseStatus.OPEN }
                    .forEach { submission ->
                        val casePending = pending.filter { it.caseId == submission.id }
                        if (casePending.isNotEmpty()) {
                            Text(
                                "پرونده شماره ${NumberFormatter.formatInteger(submission.id)}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 8.dp, bottom = 3.dp),
                            )
                            casePending.forEach { item ->
                                ApprovalChecklistRow(
                                    item = item,
                                    currencyLabel = state.currencyUnit.label,
                                    checked = item.expense.id in selectedIds,
                                    onCheckedChange = { checked ->
                                        selectedIds = if (checked) selectedIds + item.expense.id
                                        else selectedIds - item.expense.id
                                    },
                                    onReview = { onReview(item.caseId, item.expense) },
                                )
                            }
                        }
                    }

                if (selectedIds.isNotEmpty()) {
                    Text(
                        "انتخاب‌شده: ${NumberFormatter.formatInteger(selectedIds.size)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TextButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.APPROVED)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("تأیید انتخاب‌شده‌ها") }
                        TextButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.REJECTED)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("رد انتخاب‌شده‌ها", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }

            ExpenseApprovalMode.SWIPE -> {
                val current = pending.getOrNull(swipeIndex.coerceIn(0, pending.lastIndex))
                if (current != null) {
                    Text(
                        "فاکتور ${NumberFormatter.formatInteger(swipeIndex + 1)} از ${NumberFormatter.formatInteger(pending.size)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .pointerInput(current.expense.id, state.saving) {
                                var dragDistance = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { change, dragAmount ->
                                        dragDistance += dragAmount
                                        change.consume()
                                    },
                                    onDragEnd = {
                                        if (!state.saving) {
                                            when {
                                                dragDistance > 100f -> viewModel.decideExpense(
                                                    current.caseId,
                                                    current.expense.id,
                                                    SubmissionDecision.APPROVED,
                                                )
                                                dragDistance < -100f -> {
                                                    swipeIndex = (swipeIndex + 1) % pending.size
                                                }
                                            }
                                        }
                                    },
                                )
                            },
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            if (current.expense.invoiceNumber.isNotBlank()) {
                                Text(
                                    "فاکتور شماره ${current.expense.invoiceNumber}",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                            } else {
                                Text("فاکتور بدون شماره", style = MaterialTheme.typography.titleMedium)
                            }
                            Text(DateFormatter.format(current.expense.dateEpochDay))
                            Text(
                                current.expense.description,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                NumberFormatter.formatMoney(current.expense.amountToman, state.currencyUnit),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                "پرونده شماره ${NumberFormatter.formatInteger(current.caseId)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Text(
                        "سوایپ به راست: تأیید کامل  •  سوایپ به چپ: فاکتور بعدی",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpense(
                                    current.caseId,
                                    current.expense.id,
                                    SubmissionDecision.REJECTED,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("رد", color = MaterialTheme.colorScheme.error)
                        }
                        TextButton(
                            enabled = !state.saving,
                            onClick = { onReview(current.caseId, current.expense) },
                            modifier = Modifier.weight(1f),
                        ) { Text("تأیید با مبلغ دلخواه") }
                        TextButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpense(
                                    current.caseId,
                                    current.expense.id,
                                    SubmissionDecision.APPROVED,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text("تأیید کامل") }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(
                            onClick = { swipeIndex = if (swipeIndex == 0) pending.lastIndex else swipeIndex - 1 },
                        ) { Text("قبلی") }
                        TextButton(
                            onClick = { swipeIndex = (swipeIndex + 1) % pending.size },
                        ) { Text("بعدی") }
                    }
                    TextButton(
                        enabled = !state.saving,
                        onClick = {
                            viewModel.decideExpenses(
                                pending.map { it.expense.id },
                                SubmissionDecision.APPROVED,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("تأیید همه فاکتورهای باقی‌مانده") }
                }
            }
        }
    }
}

@Composable
private fun ApprovalChecklistRow(
    item: PendingExpenseApproval,
    currencyLabel: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onReview: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Column(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onReview)
                .padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                item.expense.invoiceNumber.takeIf { it.isNotBlank() }
                    ?.let { "فاکتور $it" } ?: item.expense.description,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
            )
            Text(
                "${DateFormatter.format(item.expense.dateEpochDay)}  •  ${item.expense.description}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Text(
                NumberFormatter.formatMoney(item.expense.amountToman, ir.hoboho.shooting.domain.model.CurrencyUnit.values().firstOrNull { it.label == currencyLabel } ?: ir.hoboho.shooting.domain.model.CurrencyUnit.TOMAN),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        TextButton(onClick = onReview) { Text("بررسی") }
    }
}
