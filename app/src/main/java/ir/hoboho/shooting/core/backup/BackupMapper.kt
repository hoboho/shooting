package ir.hoboho.shooting.core.backup

import ir.hoboho.shooting.domain.ShootingCalculator
import ir.hoboho.shooting.domain.Validator
import ir.hoboho.shooting.domain.model.AppSettings
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.PointType
import ir.hoboho.shooting.domain.model.Project
import ir.hoboho.shooting.domain.model.ShootingOperation
import ir.hoboho.shooting.domain.model.ThemeMode
import ir.hoboho.shooting.domain.model.CurrencyUnit
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.finance.PettyCashReceipt
import ir.hoboho.shooting.domain.finance.FinancialExpense
import ir.hoboho.shooting.domain.finance.ExpenseDecisionStatus
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionCase
import ir.hoboho.shooting.domain.finance.ExpenseSubmissionAttempt
import ir.hoboho.shooting.domain.finance.SubmissionCaseStatus
import ir.hoboho.shooting.domain.finance.SubmissionDecision

/** Thrown when a backup cannot be mapped without losing data. */
class BackupIntegrityException(message: String) : IllegalArgumentException(message)

/**
 * Converts between domain data and the versioned backup payload.
 *
 * Local ids are replaced by stable uuids in the file and rebuilt deterministically
 * on import. Unresolvable references are an error, never a silently dropped row.
 */
object BackupMapper {

    // v2.2.2 and earlier stored the entered FAT value with the ODC prefix injected.
    private const val FAT_CODE_NORMALIZATION_VERSION_CODE = 2020003

    fun toPayload(
        data: BackupData,
        appVersionName: String,
        appVersionCode: Int,
        exportedAtEpochMilli: Long,
        formatVersion: Int = BackupCodec.FORMAT_VERSION,
    ): BackupPayload {
        val projectUuid = data.projects.associate { it.id to it.uuid }
        val workdayUuid = data.workdays.associate { it.id to it.uuid }
        val cableCore = data.cableTypes.associate { it.id to it.coreCount }
        val categoryName = data.categories.associate { it.id to it.name }
        val financialExpenseUuid = data.financialExpenses.associate { it.id to it.uuid }
        val submissionCaseUuid = data.submissionCases.associate { it.id to it.uuid }
        return BackupPayload(
            formatVersion = formatVersion,
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            exportedAtEpochMilli = exportedAtEpochMilli,
            settings = SettingsDto(
                themeMode = data.settings.themeMode.name,
                defaultProjectUuid = data.settings.defaultProjectId?.let { projectUuid[it] }.orEmpty(),
                lastBackupEpochMilli = data.settings.lastBackupEpochMilli,
                operatorName = data.settings.operatorName,
                currencyUnit = data.settings.currencyUnit.name,
            ),
            projects = data.projects.map {
                ProjectDto(it.uuid, it.name, it.workArea, it.employer, it.supervisor,
                    it.description, it.active, it.createdAt, it.updatedAt)
            },
            workdays = data.workdays.map {
                WorkdayDto(it.uuid, projectUuid[it.projectId].orEmpty(), it.dateEpochDay,
                    it.workArea, it.employer, it.supervisor, it.workerCount, it.notes,
                    it.totalLengthMeters, it.createdAt, it.updatedAt)
            },
            operations = data.operations.map {
                OperationDto(it.uuid, workdayUuid[it.workdayId].orEmpty(), it.startType.name,
                    it.startCode, it.startMeter, it.endType.name, it.endCode, it.endMeter,
                    cableCore[it.cableTypeId] ?: 0, it.lengthMeters, it.createdAt, it.updatedAt)
            },
            cableTypes = data.cableTypes.map { CableTypeDto(it.coreCount, it.label, it.active, it.sortOrder) },
            categories = data.categories.map { CategoryDto(it.name, it.active, it.sortOrder) },
            expenses = data.expenses.map {
                ExpenseDto(it.uuid, it.dateEpochDay, categoryName[it.categoryId].orEmpty(),
                    it.amountToman, it.description, it.receiptReference,
                    it.projectId?.let { id -> projectUuid[id] }.orEmpty(),
                    it.workdayId?.let { id -> workdayUuid[id] }.orEmpty(),
                    it.createdAt, it.updatedAt, it.companyApproved)
            },
            settlements = emptyList(),
            companyPayments = data.companyPayments.map {
                CompanyPaymentDto(it.uuid, it.amountToman, it.dateEpochDay,
                    it.receiptReference, it.note, it.createdAt)
            },
            cashLedger = data.cashLedger.orEmpty(),
            pettyCashReceipts = data.pettyCashReceipts.map {
                PettyCashReceiptDto(it.uuid, it.dateEpochDay, it.amountToman, it.description, it.createdAtEpochMilli, it.updatedAtEpochMilli)
            },
            financialExpenses = data.financialExpenses.map {
                FinancialExpenseDto(it.uuid, it.dateEpochDay, it.amountToman, it.description, it.status.name, it.createdAtEpochMilli, it.updatedAtEpochMilli)
            },
            submissionCases = data.submissionCases.map { submission ->
                ExpenseSubmissionCaseDto(
                    uuid = submission.uuid,
                    createdAt = submission.createdAtEpochMilli,
                    closedAt = submission.closedAtEpochMilli,
                    status = submission.status.name,
                    expenseUuids = submission.expenseIds.map { id ->
                        financialExpenseUuid[id] ?: throw BackupIntegrityException("Unknown financial expense id: $id")
                    },
                )
            },
            submissionAttempts = data.submissionAttempts.map { attempt ->
                ExpenseSubmissionAttemptDto(
                    uuid = attempt.uuid,
                    caseUuid = submissionCaseUuid[attempt.caseId]
                        ?: throw BackupIntegrityException("Unknown submission case id: ${attempt.caseId}"),
                    expenseUuid = financialExpenseUuid[attempt.expenseId]
                        ?: throw BackupIntegrityException("Unknown financial expense id: ${attempt.expenseId}"),
                    submittedAt = attempt.submittedAtEpochMilli,
                    decidedAt = attempt.decidedAtEpochMilli,
                    decision = attempt.decision?.name,
                )
            },
        )
    }

    /** Rebuilds domain rows with fresh sequential local ids. */
    fun toData(payload: BackupPayload): BackupData {
        val projectNames = payload.projects.associate { it.uuid to it.name }

        fun resolve(map: Map<String, Long>, key: String, what: String, allowBlank: Boolean = false): Long? {
            if (key.isBlank()) {
                if (allowBlank) return null
                throw BackupIntegrityException("Missing $what reference")
            }
            return map[key] ?: throw BackupIntegrityException("Unknown $what reference: $key")
        }

        val projects = payload.projects.mapIndexed { i, p ->
            Project(i + 1L, p.uuid, p.name, p.workArea, p.employer, p.supervisor,
                p.description, p.active, p.createdAt, p.updatedAt)
        }
        val projectIds = payload.projects.mapIndexed { i, p -> p.uuid to (i + 1L) }.toMap()
        val workdays = payload.workdays.mapIndexed { i, w ->
            Workday(
                id = i + 1L, uuid = w.uuid,
                projectId = resolve(projectIds, w.projectUuid, "project")!!,
                projectName = projectNames[w.projectUuid].orEmpty(),
                dateEpochDay = w.dateEpochDay, workArea = w.workArea, employer = w.employer,
                supervisor = w.supervisor, workerCount = w.workerCount, notes = w.notes,
                totalLengthMeters = w.totalLengthMeters, createdAt = w.createdAt, updatedAt = w.updatedAt,
            )
        }
        val workdayIds = payload.workdays.mapIndexed { i, w -> w.uuid to (i + 1L) }.toMap()
        val cableIds = payload.cableTypes.mapIndexed { i, cable -> cable.coreCount to (i + 1L) }.toMap()
        val operations = payload.operations.mapIndexed { i, o ->
            ShootingOperation(
                id = i + 1L, uuid = o.uuid,
                workdayId = resolve(workdayIds, o.workdayUuid, "workday")!!,
                startType = PointType.fromName(o.startType), startCode = o.startCode,
                startMeter = o.startMeter, endType = PointType.fromName(o.endType),
                endCode = if (
                    payload.appVersionCode < FAT_CODE_NORMALIZATION_VERSION_CODE &&
                    o.startType == "ODC" && o.endType == "FAT" &&
                    o.startCode.isNotEmpty() && o.endCode.startsWith(o.startCode)
                ) o.endCode.removePrefix(o.startCode) else o.endCode,
                endMeter = o.endMeter,
                cableTypeId = cableIds[o.cableTypeCoreCount]
                    ?: throw BackupIntegrityException("Unknown cable type: ${o.cableTypeCoreCount}"),
                lengthMeters = ShootingCalculator.lengthMeters(o.startMeter, o.endMeter),
                createdAt = o.createdAt, updatedAt = o.updatedAt,
            )
        }
        val receipts = if (payload.pettyCashReceipts.isNotEmpty()) {
            payload.pettyCashReceipts.mapIndexed { index, receipt ->
                PettyCashReceipt(
                    id = index + 1L,
                    dateEpochDay = receipt.dateEpochDay,
                    amountToman = receipt.amountToman,
                    description = receipt.description,
                    uuid = receipt.uuid,
                    createdAtEpochMilli = receipt.createdAt,
                    updatedAtEpochMilli = receipt.updatedAt,
                )
            }
        } else {
            payload.companyPayments.mapIndexed { index, payment ->
                PettyCashReceipt(
                    id = index + 1L,
                    dateEpochDay = payment.dateEpochDay,
                    amountToman = payment.amountToman,
                    description = payment.receiptReference.ifBlank { payment.note },
                    uuid = payment.uuid,
                    createdAtEpochMilli = payment.createdAt,
                    updatedAtEpochMilli = payment.createdAt,
                )
            }
        }
        val financialExpenses = if (payload.financialExpenses.isNotEmpty()) {
            payload.financialExpenses.mapIndexed { index, expense ->
                FinancialExpense(
                    id = index + 1L,
                    dateEpochDay = expense.dateEpochDay,
                    amountToman = expense.amountToman,
                    description = expense.description,
                    status = runCatching { ExpenseDecisionStatus.valueOf(expense.status) }
                        .getOrDefault(ExpenseDecisionStatus.READY_TO_SUBMIT),
                    uuid = expense.uuid,
                    createdAtEpochMilli = expense.createdAt,
                    updatedAtEpochMilli = expense.updatedAt,
                )
            }
        } else {
            payload.expenses.mapIndexed { index, expense ->
                FinancialExpense(
                    id = index + 1L,
                    dateEpochDay = expense.dateEpochDay,
                    amountToman = expense.amountToman,
                    description = expense.description,
                    status = if (expense.companyApproved) ExpenseDecisionStatus.APPROVED
                        else ExpenseDecisionStatus.READY_TO_SUBMIT,
                    uuid = expense.uuid,
                    createdAtEpochMilli = expense.createdAt,
                    updatedAtEpochMilli = expense.updatedAt,
                )
            }
        }
        val financialExpenseIds = financialExpenses.associate { it.uuid to it.id }
        val submissionCaseIds = payload.submissionCases.mapIndexed { index, case -> case.uuid to (index + 1L) }.toMap()
        val submissionCases = payload.submissionCases.mapIndexed { index, case ->
            ExpenseSubmissionCase(
                id = index + 1L,
                createdAtEpochMilli = case.createdAt,
                expenseIds = case.expenseUuids.map { uuid ->
                    financialExpenseIds[uuid] ?: throw BackupIntegrityException("Unknown submission expense: $uuid")
                },
                status = runCatching { SubmissionCaseStatus.valueOf(case.status) }
                    .getOrDefault(SubmissionCaseStatus.OPEN),
                uuid = case.uuid,
                closedAtEpochMilli = case.closedAt,
            )
        }
        val submissionAttempts = payload.submissionAttempts.mapIndexed { index, attempt ->
            ExpenseSubmissionAttempt(
                id = index + 1L,
                caseId = submissionCaseIds[attempt.caseUuid]
                    ?: throw BackupIntegrityException("Unknown submission case: ${attempt.caseUuid}"),
                expenseId = financialExpenseIds[attempt.expenseUuid]
                    ?: throw BackupIntegrityException("Unknown submission expense: ${attempt.expenseUuid}"),
                submittedAtEpochMilli = attempt.submittedAt,
                decidedAtEpochMilli = attempt.decidedAt,
                decision = attempt.decision?.let {
                    runCatching { SubmissionDecision.valueOf(it) }.getOrNull()
                },
                uuid = attempt.uuid,
            )
        }
        val settings = AppSettings(
            themeMode = runCatching { ThemeMode.valueOf(payload.settings.themeMode) }
                .getOrDefault(ThemeMode.SYSTEM),
            defaultProjectId = payload.settings.defaultProjectUuid.takeIf { it.isNotBlank() }
                ?.let { projectIds[it] },
            lastBackupEpochMilli = payload.settings.lastBackupEpochMilli,
            operatorName = payload.settings.operatorName,
            currencyUnit = runCatching { CurrencyUnit.valueOf(payload.settings.currencyUnit) }
                .getOrDefault(CurrencyUnit.TOMAN),
        )
        return BackupData(
            settings = settings,
            projects = projects,
            workdays = workdays,
            operations = operations,
            cableTypes = payload.cableTypes.mapIndexed { i, c ->
                CableType(i + 1L, c.coreCount, c.label, c.active, c.sortOrder)
            },
            categories = emptyList(),
            expenses = emptyList(),
            companyPayments = emptyList(),
            cashLedger = if (payload.formatVersion >= 2) payload.cashLedger else null,
            pettyCashReceipts = receipts,
            financialExpenses = financialExpenses,
            submissionCases = submissionCases,
            submissionAttempts = submissionAttempts,
        )
    }

    /** Structural + business validation performed before any write. */
    fun validate(payload: BackupPayload): List<String> = buildList {
        if (payload.formatVersion !in 1..BackupCodec.FORMAT_VERSION) {
            add("نسخه قالب پشتیبانی نمی شود: ${payload.formatVersion}")
        }
        if (payload.formatVersion >= 3) {
            if (payload.categories.isNotEmpty() || payload.expenses.isNotEmpty() ||
                payload.settlements.isNotEmpty() || payload.companyPayments.isNotEmpty() ||
                payload.cashLedger.isNotEmpty()
            ) add("نسخه جدید پشتیبان نباید شامل ساختار مالی قدیمی باشد")

            val receiptIds = payload.pettyCashReceipts.map { it.uuid }
            val expenseIds = payload.financialExpenses.map { it.uuid }
            val caseIds = payload.submissionCases.map { it.uuid }
            val attemptIds = payload.submissionAttempts.map { it.uuid }
            if (receiptIds.any { it.isBlank() } || receiptIds.toSet().size != receiptIds.size)
                add("شناسه تنخواه دریافتی تکراری یا نامعتبر است")
            if (expenseIds.any { it.isBlank() } || expenseIds.toSet().size != expenseIds.size)
                add("شناسه هزینه تکراری یا نامعتبر است")
            if (caseIds.any { it.isBlank() } || caseIds.toSet().size != caseIds.size)
                add("شناسه پرونده ارسال تکراری یا نامعتبر است")
            if (attemptIds.any { it.isBlank() } || attemptIds.toSet().size != attemptIds.size)
                add("شناسه تلاش ارسال تکراری یا نامعتبر است")
            payload.pettyCashReceipts.filter { it.amountToman <= 0L }
                .forEach { add("مبلغ تنخواه دریافتی نامعتبر است: ${it.uuid}") }
            payload.financialExpenses.forEach { expense ->
                if (expense.amountToman <= 0L) add("مبلغ هزینه نامعتبر است: ${expense.uuid}")
                if (runCatching { ExpenseDecisionStatus.valueOf(expense.status) }.isFailure)
                    add("وضعیت هزینه نامعتبر است: ${expense.uuid}")
            }
            val financialExpenseIds = expenseIds.toSet()
            val caseUuidSet = caseIds.toSet()
            val activeExpenseIds = mutableSetOf<String>()
            payload.submissionCases.forEach { submission ->
                if (runCatching { SubmissionCaseStatus.valueOf(submission.status) }.isFailure)
                    add("وضعیت پرونده ارسال نامعتبر است: ${submission.uuid}")
                if (submission.expenseUuids.isEmpty() || submission.expenseUuids.toSet().size != submission.expenseUuids.size)
                    add("فهرست هزینه‌های پرونده نامعتبر است: ${submission.uuid}")
                submission.expenseUuids.filter { it !in financialExpenseIds }
                    .forEach { add("هزینه ناموجود در پرونده: $it") }
                if (submission.status == SubmissionCaseStatus.OPEN.name) {
                    submission.expenseUuids.forEach { uuid ->
                        if (!activeExpenseIds.add(uuid)) add("هزینه در چند پرونده فعال ثبت شده است: $uuid")
                    }
                }
            }
            payload.submissionAttempts.forEach { attempt ->
                if (attempt.caseUuid !in caseUuidSet || attempt.expenseUuid !in financialExpenseIds)
                    add("ارجاع تلاش ارسال نامعتبر است: ${attempt.uuid}")
                if (attempt.decision != null &&
                    runCatching { SubmissionDecision.valueOf(attempt.decision) }.isFailure
                ) add("نتیجه تلاش ارسال نامعتبر است: ${attempt.uuid}")
                if ((attempt.decision == null) != (attempt.decidedAt == null))
                    add("زمان تعیین تکلیف تلاش ارسال نامعتبر است: ${attempt.uuid}")
            }
        }
        if (payload.formatVersion >= 2) {
            val entries = payload.cashLedger
            val byUuid = entries.associateBy { it.uuid }
            if (entries.any { it.uuid.isBlank() || it.idempotencyKey.isBlank() || it.originUuid.isBlank() } ||
                byUuid.size != entries.size || entries.map { it.idempotencyKey }.toSet().size != entries.size
            ) add("شناسه گردش نقدی نامعتبر یا تکراری است")
            entries.forEach { entry ->
                if (entry.originType !in setOf("RECEIPT", "EXPENSE", "REVERSAL")) add("نوع گردش نقدی نامعتبر است: ${entry.uuid}")
                if (entry.reversalOfUuid.isNotBlank()) {
                    val original = byUuid[entry.reversalOfUuid]
                    if (entry.originType != "REVERSAL" || original == null ||
                        original.originType != "EXPENSE" || original.originUuid != entry.originUuid
                    ) add("ارجاع برگشت گردش نقدی نامعتبر است: ${entry.uuid}")
                }
            }
        }
        if (payload.formatVersion >= 2) {
            val entries = payload.cashLedger
            for (entry in entries) {
                if ((entry.originType == "EXPENSE" && entry.amountToman >= 0L) ||
                    (entry.originType in setOf("RECEIPT", "REVERSAL") && entry.amountToman <= 0L)
                ) add("مبلغ گردش نقدی نامعتبر است: ${entry.uuid}")
            }
            val expenseUuids = payload.expenses.map { it.uuid }.toSet()
            val paymentUuids = payload.companyPayments.map { it.uuid }.toSet()
            if (entries.any { it.originType == "RECEIPT" && it.originUuid !in paymentUuids })
                add("گردش نقدی بدون دریافتی است")
            entries.filter { it.originType in setOf("EXPENSE", "REVERSAL") && it.originUuid !in expenseUuids }
                .groupBy { it.originUuid }.forEach { (uuid, movements) ->
                    val total = runCatching { movements.fold(0L) { sum, e -> Math.addExact(sum, e.amountToman) } }.getOrNull()
                    if (total != 0L) add("گردش هزینه حذف‌شده نامتوازن است: $uuid")
                }
            for (expense in payload.expenses) {
                val movements = entries.filter { it.originUuid == expense.uuid && it.originType in setOf("EXPENSE", "REVERSAL") }
                val total = runCatching { movements.fold(0L) { sum, e -> Math.addExact(sum, e.amountToman) } }.getOrNull()
                val expected = if (expense.companyApproved) -expense.amountToman else 0L
                if (total == null || total != expected || (expense.companyApproved && movements.none { it.originType == "EXPENSE" }))
                    add("گردش نقدی با هزینه ناسازگار است: ${expense.uuid}")
            }
            for (payment in payload.companyPayments) {
                val movements = entries.filter { it.originUuid == payment.uuid && it.originType == "RECEIPT" }
                val total = runCatching { movements.fold(0L) { sum, e -> Math.addExact(sum, e.amountToman) } }.getOrNull()
                if (movements.isEmpty() || total != payment.amountToman)
                    add("گردش نقدی با دریافتی ناسازگار است: ${payment.uuid}")
            }
        }
        val projectUuids = payload.projects.map { it.uuid }.toSet()
        val workdayUuids = payload.workdays.map { it.uuid }.toSet()
        val expenseUuids = payload.expenses.map { it.uuid }.toSet()
        val operationUuids = payload.operations.map { it.uuid }.toSet()
        val companyPaymentUuids = payload.companyPayments.map { it.uuid }.toSet()
        val legacyReceiptUuids = payload.settlements.map { "legacy-settlement-${it.uuid}" }
        payload.settlements.filter { it.amountToman <= 0L }.forEach {
            add("مبلغ دریافتی قدیمی نامعتبر است: ${it.uuid}")
        }
        if (projectUuids.size != payload.projects.size) add("شناسه پروژه تکراری است")
        if (workdayUuids.size != payload.workdays.size) add("شناسه گزارش تکراری است")
        if (expenseUuids.size != payload.expenses.size) add("شناسه هزینه تکراری است")
        if (operationUuids.size != payload.operations.size) add("شناسه عملیات تکراری است")
        if (companyPaymentUuids.size != payload.companyPayments.size ||
            (companyPaymentUuids intersect legacyReceiptUuids.toSet()).isNotEmpty() ||
            legacyReceiptUuids.toSet().size != legacyReceiptUuids.size
        ) add("شناسه دریافتی تکراری است")
        payload.companyPayments.filter { it.amountToman <= 0L }.forEach { add("مبلغ دریافتی نامعتبر است: ${it.uuid}") }
        if (payload.projects.map { it.name }.toSet().size != payload.projects.size) add("نام پروژه در فایل پشتیبان تکراری است")
        if (payload.cableTypes.map { it.coreCount }.toSet().size != payload.cableTypes.size) add("تعداد کور کابل در فایل پشتیبان تکراری است")
        if (payload.categories.map { it.name }.toSet().size != payload.categories.size) add("نام دسته هزینه در فایل پشتیبان تکراری است")
        payload.workdays.filter { it.projectUuid !in projectUuids }.forEach { add("گزارش بدون پروژه: ${it.uuid}") }
        payload.operations.filter { it.workdayUuid !in workdayUuids }.forEach { add("عملیات بدون گزارش: ${it.uuid}") }
        payload.expenses.filter { it.projectUuid.isNotBlank() && it.projectUuid !in projectUuids }
            .forEach { add("هزینه با پروژه نامعتبر: ${it.uuid}") }
        payload.expenses.filter { it.workdayUuid.isNotBlank() && it.workdayUuid !in workdayUuids }
            .forEach { add("هزینه با گزارش نامعتبر: ${it.uuid}") }
        payload.expenses.filter { it.amountToman < 0 }.forEach { add("مبلغ هزینه نامعتبر: ${it.uuid}") }
        payload.operations.forEach { op ->
            if (op.startMeter < 0 || op.endMeter < 0) {
                add("کنتور نامعتبر: ${op.uuid}")
            } else if (op.lengthMeters != ShootingCalculator.lengthMeters(op.startMeter, op.endMeter)) {
                add("طول ذخیره شده عملیات ناسازگار است: ${op.uuid}")
            }
        }
        if (!Validator.expensesAreConsistent(toExpenseShapesOrEmpty(payload))) {
            add("داده های هزینه ناسازگار است")
        }
    }

    /** Lightweight shape used only for the consistency guard above. */
    private fun toExpenseShapesOrEmpty(payload: BackupPayload): List<Expense> =
        payload.expenses.map {
            Expense(
                amountToman = it.amountToman,
                companyApproved = it.companyApproved,
                dateEpochDay = it.dateEpochDay,
                categoryId = 0L,
            )
        }
}
