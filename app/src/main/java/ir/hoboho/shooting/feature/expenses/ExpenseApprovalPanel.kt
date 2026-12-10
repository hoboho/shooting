package ir.hoboho.shooting.feature.expenses

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import ir.hoboho.shooting.core.format.DateFormatter
import ir.hoboho.shooting.core.format.NumberFormatter
import ir.hoboho.shooting.core.format.PersianDigits
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision
import ir.hoboho.shooting.domain.model.CurrencyUnit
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
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (mode == ExpenseApprovalMode.CHECKLIST) {
                Button(
                    onClick = { mode = ExpenseApprovalMode.CHECKLIST },
                    modifier = Modifier.weight(1f).height(48.dp),
                    contentPadding = ButtonDefaults.ContentPadding,
                ) { Text("چک‌لیست", textAlign = TextAlign.Center, maxLines = 1) }
            } else {
                OutlinedButton(
                    onClick = { mode = ExpenseApprovalMode.CHECKLIST },
                    modifier = Modifier.weight(1f).height(48.dp),
                    contentPadding = ButtonDefaults.ContentPadding,
                ) { Text("چک‌لیست", textAlign = TextAlign.Center, maxLines = 1) }
            }
            if (mode == ExpenseApprovalMode.SWIPE) {
                Button(
                    onClick = { mode = ExpenseApprovalMode.SWIPE },
                    modifier = Modifier.weight(1f).height(48.dp),
                    contentPadding = ButtonDefaults.ContentPadding,
                ) { Text("مرور با سوایپ", textAlign = TextAlign.Center, maxLines = 1) }
            } else {
                OutlinedButton(
                    onClick = { mode = ExpenseApprovalMode.SWIPE },
                    modifier = Modifier.weight(1f).height(48.dp),
                    contentPadding = ButtonDefaults.ContentPadding,
                ) { Text("مرور با سوایپ", textAlign = TextAlign.Center, maxLines = 1) }
            }
        }
        Text(
            "در انتظار پاسخ: ${NumberFormatter.formatInteger(pending.size)} فاکتور",
            modifier = Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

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
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { selectedIds = pendingIds },
                        modifier = Modifier.weight(1f).height(48.dp),
                        contentPadding = ButtonDefaults.ContentPadding,
                    ) {
                        Text("انتخاب همه", textAlign = TextAlign.Center, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { selectedIds = emptySet() },
                        modifier = Modifier.weight(1f).height(48.dp),
                        contentPadding = ButtonDefaults.ContentPadding,
                    ) {
                        Text("لغو انتخاب", textAlign = TextAlign.Center, maxLines = 1)
                    }
                }

                state.submissionCases
                    .filter { it.status == SubmissionCaseStatus.OPEN }
                    .forEach { submission ->
                        val casePending = pending.filter { it.caseId == submission.id }
                        if (casePending.isNotEmpty()) {
                            Text(
                                "پرونده شماره ${PersianDigits.toPersian(submission.id.toString())}",
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.padding(top = 8.dp, bottom = 3.dp),
                            )
                            casePending.forEach { item ->
                                ApprovalChecklistRow(
                                    item = item,
                                    currencyUnit = state.currencyUnit,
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
                        Button(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.APPROVED)
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = ButtonDefaults.ContentPadding,
                        ) {
                            Text("تأیید انتخاب‌ها", textAlign = TextAlign.Center, maxLines = 1)
                        }
                        OutlinedButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.REJECTED)
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = ButtonDefaults.ContentPadding,
                        ) {
                            Text(
                                "رد انتخاب‌ها",
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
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
                                    onDragStart = { dragDistance = 0f },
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
                                "پرونده شماره ${PersianDigits.toPersian(current.caseId.toString())}",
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
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpense(
                                    current.caseId,
                                    current.expense.id,
                                    SubmissionDecision.REJECTED,
                                )
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = ButtonDefaults.ContentPadding,
                        ) {
                            Text(
                                "رد فاکتور",
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                            )
                        }
                        Button(
                            enabled = !state.saving,
                            onClick = {
                                viewModel.decideExpense(
                                    current.caseId,
                                    current.expense.id,
                                    SubmissionDecision.APPROVED,
                                )
                            },
                            modifier = Modifier.weight(1f).height(48.dp),
                            contentPadding = ButtonDefaults.ContentPadding,
                        ) {
                            Text("تأیید کامل", textAlign = TextAlign.Center, maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        enabled = !state.saving,
                        onClick = { onReview(current.caseId, current.expense) },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("تأیید با مبلغ دلخواه", textAlign = TextAlign.Center, maxLines = 1)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { swipeIndex = if (swipeIndex == 0) pending.lastIndex else swipeIndex - 1 },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) { Text("قبلی", textAlign = TextAlign.Center, maxLines = 1) }
                        OutlinedButton(
                            onClick = { swipeIndex = (swipeIndex + 1) % pending.size },
                            modifier = Modifier.weight(1f).height(48.dp),
                        ) { Text("بعدی", textAlign = TextAlign.Center, maxLines = 1) }
                    }
                    FilledTonalButton(
                        enabled = !state.saving,
                        onClick = {
                            viewModel.decideExpenses(
                                pending.map { it.expense.id },
                                SubmissionDecision.APPROVED,
                            )
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) {
                        Text("تأیید همه فاکتورهای باقی‌مانده", textAlign = TextAlign.Center, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun ApprovalChecklistRow(
    item: PendingExpenseApproval,
    currencyUnit: CurrencyUnit,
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
                NumberFormatter.formatMoney(item.expense.amountToman, currencyUnit),
                style = MaterialTheme.typography.labelMedium,
            )
        }
        OutlinedButton(
            onClick = onReview,
            modifier = Modifier.height(48.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        ) {
            Text("جزئیات", maxLines = 1)
        }
    }
}
