package ir.hoboho.shooting.feature.expenses

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = mode == ExpenseApprovalMode.CHECKLIST,
                    onClick = { mode = ExpenseApprovalMode.CHECKLIST },
                    label = {
                        Text(
                            "چک‌لیست و تأیید گروهی",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                )
                FilterChip(
                    selected = mode == ExpenseApprovalMode.SWIPE,
                    onClick = { mode = ExpenseApprovalMode.SWIPE },
                    label = {
                        Text(
                            "مرور تک‌به‌تک",
                            modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                        )
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                )
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "در انتظار پاسخ: ${NumberFormatter.formatInteger(pending.size)} فاکتور",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (pending.isEmpty()) {
                Text(
                    "فاکتور ارسال‌شده‌ای در انتظار تأیید نیست.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                when (mode) {
                    ExpenseApprovalMode.CHECKLIST -> ChecklistApprovalContent(
                        state = state,
                        pending = pending,
                        pendingIds = pendingIds,
                        selectedIds = selectedIds,
                        onSelectionChanged = { selectedIds = it },
                        onReview = onReview,
                        onApproveSelected = {
                            viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.APPROVED)
                        },
                        onRejectSelected = {
                            viewModel.decideExpenses(selectedIds.toList(), SubmissionDecision.REJECTED)
                        },
                    )

                    ExpenseApprovalMode.SWIPE -> SwipeApprovalContent(
                        state = state,
                        pending = pending,
                        index = swipeIndex,
                        onIndexChanged = { swipeIndex = it },
                        onReview = onReview,
                        onApprove = { item ->
                            viewModel.decideExpense(
                                item.caseId,
                                item.expense.id,
                                SubmissionDecision.APPROVED,
                            )
                        },
                        onReject = { item ->
                            viewModel.decideExpense(
                                item.caseId,
                                item.expense.id,
                                SubmissionDecision.REJECTED,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ChecklistApprovalContent(
    state: FinancialUiState,
    pending: List<PendingExpenseApproval>,
    pendingIds: Set<Long>,
    selectedIds: Set<Long>,
    onSelectionChanged: (Set<Long>) -> Unit,
    onReview: (Long, FinancialExpense) -> Unit,
    onApproveSelected: () -> Unit,
    onRejectSelected: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            onClick = { onSelectionChanged(pendingIds) },
            modifier = Modifier.weight(1f).height(48.dp),
            contentPadding = ButtonDefaults.ContentPadding,
        ) {
            Text("انتخاب همه", textAlign = TextAlign.Center, maxLines = 1)
        }
        OutlinedButton(
            onClick = { onSelectionChanged(emptySet()) },
            modifier = Modifier.weight(1f).height(48.dp),
            contentPadding = ButtonDefaults.ContentPadding,
        ) {
            Text("پاک‌کردن انتخاب", textAlign = TextAlign.Center, maxLines = 1)
        }
    }

    pending.groupBy { it.caseId }.forEach { (caseId, caseItems) ->
        Text(
            "پرونده شماره ${PersianDigits.toPersian(caseId.toString())}",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        caseItems.forEach { item ->
            ApprovalChecklistRow(
                item = item,
                currencyUnit = state.currencyUnit,
                checked = item.expense.id in selectedIds,
                onCheckedChange = { checked ->
                    onSelectionChanged(
                        if (checked) selectedIds + item.expense.id else selectedIds - item.expense.id,
                    )
                },
                onReview = { onReview(item.caseId, item.expense) },
            )
        }
    }

    if (selectedIds.isNotEmpty()) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                "${NumberFormatter.formatInteger(selectedIds.size)} فاکتور انتخاب شده",
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(
                enabled = !state.saving,
                onClick = onApproveSelected,
                modifier = Modifier.weight(1f).height(48.dp),
                contentPadding = ButtonDefaults.ContentPadding,
            ) {
                Text("تأیید انتخاب‌ها", textAlign = TextAlign.Center, maxLines = 1)
            }
            OutlinedButton(
                enabled = !state.saving,
                onClick = onRejectSelected,
                modifier = Modifier.weight(1f).height(48.dp),
                contentPadding = ButtonDefaults.ContentPadding,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
            ) {
                Text("رد انتخاب‌ها", textAlign = TextAlign.Center, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SwipeApprovalContent(
    state: FinancialUiState,
    pending: List<PendingExpenseApproval>,
    index: Int,
    onIndexChanged: (Int) -> Unit,
    onReview: (Long, FinancialExpense) -> Unit,
    onApprove: (PendingExpenseApproval) -> Unit,
    onReject: (PendingExpenseApproval) -> Unit,
) {
    val current = pending.getOrNull(index.coerceIn(0, pending.lastIndex)) ?: return

    Text(
        "فاکتور ${NumberFormatter.formatInteger(index + 1)} از ${NumberFormatter.formatInteger(pending.size)}",
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(current.expense.id, state.saving) {
                var dragDistance = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragDistance = 0f },
                    onHorizontalDrag = { change, dragAmount ->
                        dragDistance += dragAmount
                        change.consume()
                    },
                    onDragEnd = {
                        if (!state.saving && dragDistance > 96.dp.toPx()) {
                            onApprove(current)
                        } else if (!state.saving && dragDistance < -96.dp.toPx()) {
                            onIndexChanged((index + 1).coerceAtMost(pending.lastIndex))
                        }
                    },
                )
            },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                current.expense.invoiceNumber.takeIf { it.isNotBlank() }
                    ?.let { "فاکتور شماره $it" } ?: "فاکتور بدون شماره",
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                DateFormatter.format(current.expense.dateEpochDay),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                current.expense.description,
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                NumberFormatter.formatMoney(current.expense.amountToman, state.currencyUnit),
                style = MaterialTheme.typography.headlineSmall,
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
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            enabled = !state.saving,
            onClick = { onReject(current) },
            modifier = Modifier.weight(1f).height(48.dp),
            contentPadding = ButtonDefaults.ContentPadding,
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.error,
            ),
        ) {
            Text("رد فاکتور", textAlign = TextAlign.Center, maxLines = 1)
        }
        Button(
            enabled = !state.saving,
            onClick = { onApprove(current) },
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
        contentPadding = ButtonDefaults.ContentPadding,
    ) {
        Text("تأیید با مبلغ دلخواه", textAlign = TextAlign.Center, maxLines = 1)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedButton(
            enabled = index > 0 && !state.saving,
            onClick = { onIndexChanged(index - 1) },
            modifier = Modifier.weight(1f).height(48.dp),
        ) {
            Text("قبلی", textAlign = TextAlign.Center)
        }
        OutlinedButton(
            enabled = index < pending.lastIndex && !state.saving,
            onClick = { onIndexChanged(index + 1) },
            modifier = Modifier.weight(1f).height(48.dp),
        ) {
            Text("بعدی", textAlign = TextAlign.Center)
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
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = true,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onReview)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    item.expense.invoiceNumber.takeIf { it.isNotBlank() }
                        ?.let { "فاکتور $it" } ?: item.expense.description,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${DateFormatter.format(item.expense.dateEpochDay)}  •  ${item.expense.description}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    NumberFormatter.formatMoney(item.expense.amountToman, currencyUnit),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            OutlinedButton(
                onClick = onReview,
                modifier = Modifier.height(48.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
            ) {
                Text("بررسی", maxLines = 1)
            }
        }
    }
}
