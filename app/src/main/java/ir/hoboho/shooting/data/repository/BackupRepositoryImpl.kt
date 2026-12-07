package ir.hoboho.shooting.data.repository

import androidx.room.withTransaction
import ir.hoboho.shooting.core.backup.BackupCounts
import ir.hoboho.shooting.core.backup.BackupData
import ir.hoboho.shooting.core.backup.BackupIntegrityException
import ir.hoboho.shooting.data.local.AppSettingDao
import ir.hoboho.shooting.data.local.CableTypeDao
import ir.hoboho.shooting.data.local.OperationDao
import ir.hoboho.shooting.data.local.ProjectDao
import ir.hoboho.shooting.data.local.ShootingDatabase
import ir.hoboho.shooting.data.local.WorkdayDao
import ir.hoboho.shooting.data.local.PettyCashReceiptDao
import ir.hoboho.shooting.data.local.PettyCashReceiptEntity
import ir.hoboho.shooting.data.local.FinancialExpenseDao
import ir.hoboho.shooting.data.local.FinancialExpenseEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionDao
import ir.hoboho.shooting.data.local.ExpenseSubmissionCaseEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionItemEntity
import ir.hoboho.shooting.data.local.ExpenseSubmissionAttemptEntity
import ir.hoboho.shooting.data.mapper.toDomain
import ir.hoboho.shooting.data.mapper.toEntities
import ir.hoboho.shooting.data.mapper.toEntity
import ir.hoboho.shooting.data.mapper.toFinanceDomain
import ir.hoboho.shooting.domain.backup.RestoreStrategy
import ir.hoboho.shooting.domain.model.Expense
import ir.hoboho.shooting.domain.model.Workday
import ir.hoboho.shooting.domain.repository.BackupRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads/writes the whole database for backup and restore.
 *
 * Restoration is one transaction with an explicit strategy. Rows are matched by
 * stable uuid (or natural key for reference data); nothing is deleted except in
 * REPLACE, where the user has confirmed it and a safety snapshot already exists.
 */
@Singleton
class BackupRepositoryImpl @Inject constructor(
    private val db: ShootingDatabase,
    private val projectDao: ProjectDao,
    private val workdayDao: WorkdayDao,
    private val operationDao: OperationDao,
    private val cableTypeDao: CableTypeDao,
    private val settingDao: AppSettingDao,
    private val pettyCashReceiptDao: PettyCashReceiptDao,
    private val financialExpenseDao: FinancialExpenseDao,
    private val expenseSubmissionDao: ExpenseSubmissionDao,
) : BackupRepository {

    override suspend fun snapshot(): BackupData = db.withTransaction {
        val projects = projectDao.getAll().map { it.toDomain() }
        val projectNames = projects.associate { it.id to it.name }
        val workdays = workdayDao.getAll().map { entity ->
            Workday(
                id = entity.id, uuid = entity.uuid, projectId = entity.projectId,
                projectName = projectNames[entity.projectId].orEmpty(),
                dateEpochDay = entity.dateEpochDay, workArea = entity.workArea,
                employer = entity.employer, supervisor = entity.supervisor,
                workerCount = entity.workerCount, notes = entity.notes,
                totalLengthMeters = entity.totalLengthMeters,
                createdAt = entity.createdAt, updatedAt = entity.updatedAt,
            )
        }
        val newReceipts = pettyCashReceiptDao.getAllOldestFirst().map { it.toFinanceDomain() }
        val newExpenses = financialExpenseDao.getAllOldestFirst().map { it.toFinanceDomain() }
        val submissionItems = expenseSubmissionDao.getAllItems()
        val submissionCases = expenseSubmissionDao.getCases().map { case ->
            case.toFinanceDomain(submissionItems.filter { it.caseId == case.id }.map { it.expenseId })
        }
        val submissionAttempts = expenseSubmissionDao.getAllAttempts().map { it.toFinanceDomain() }
        BackupData(
            settings = settingDao.getAll().toDomain(),
            projects = projects,
            workdays = workdays,
            operations = operationDao.getAll().map { it.toDomain() },
            cableTypes = cableTypeDao.getAll().map { it.toDomain() },
            categories = emptyList(),
            expenses = emptyList(),
            companyPayments = emptyList(),
            cashLedger = emptyList(),
            pettyCashReceipts = newReceipts,
            financialExpenses = newExpenses,
            submissionCases = submissionCases,
            submissionAttempts = submissionAttempts,
        )
    }


    override suspend fun counts(): BackupCounts = BackupCounts.from(snapshot())

    override suspend fun restore(data: BackupData, strategy: RestoreStrategy): BackupCounts =
        db.withTransaction {
            if (strategy == RestoreStrategy.REPLACE) {
                // Child-first order keeps every FK satisfied.
                expenseSubmissionDao.deleteAllItems()
                expenseSubmissionDao.deleteAllAttempts()
                expenseSubmissionDao.deleteAllCases()
                pettyCashReceiptDao.deleteAll()
                financialExpenseDao.deleteAll()
                operationDao.deleteAll()
                workdayDao.deleteAll()
                projectDao.deleteAll()
                cableTypeDao.deleteAll()
                settingDao.deleteAll()
            }
            val overwrite = strategy != RestoreStrategy.ADD_ONLY

            val projectUuidById = data.projects.associate { it.id to it.uuid }
            val workdayUuidById = data.workdays.associate { it.id to it.uuid }
            val cableCoreById = data.cableTypes.associate { it.id to it.coreCount }

            val cableIds = HashMap<Int, Long>()
            for (type in data.cableTypes) {
                val existing = cableTypeDao.getByCoreCount(type.coreCount)
                if (existing == null) {
                    cableIds[type.coreCount] = cableTypeDao.upsert(type.copy(id = 0L).toEntity())
                } else {
                    if (overwrite) {
                        cableTypeDao.upsert(type.copy(id = existing.id).toEntity())
                    }
                    cableIds[type.coreCount] = existing.id
                }
            }

            val projectIds = HashMap<String, Long>()
            for (project in data.projects) {
                val existing = projectDao.getByUuid(project.uuid)
                if (existing == null) {
                    projectIds[project.uuid] = projectDao.upsert(project.copy(id = 0L).toEntity())
                } else {
                    if (overwrite) projectDao.upsert(project.copy(id = existing.id).toEntity())
                    projectIds[project.uuid] = existing.id
                }
            }

            val workdayIds = HashMap<String, Long>()
            for (workday in data.workdays) {
                val projectUuid = projectUuidById[workday.projectId]
                    ?: throw BackupIntegrityException("Workday has no project: ${workday.uuid}")
                val projectId = projectIds[projectUuid]
                    ?: throw BackupIntegrityException("Unknown project: $projectUuid")
                val existing = workdayDao.getByUuid(workday.uuid)
                if (existing == null) {
                    workdayIds[workday.uuid] = workdayDao.upsert(
                        workday.copy(id = 0L, projectId = projectId).toEntity(),
                    )
                } else {
                    if (overwrite) {
                        workdayDao.upsert(workday.copy(id = existing.id, projectId = projectId).toEntity())
                    }
                    workdayIds[workday.uuid] = existing.id
                }
            }

            var importedOperations = 0
            for (operation in data.operations) {
                val workdayUuid = workdayUuidById[operation.workdayId]
                    ?: throw BackupIntegrityException("Operation has no workday: ${operation.uuid}")
                val workdayId = workdayIds[workdayUuid]
                    ?: throw BackupIntegrityException("Unknown workday: $workdayUuid")
                val core = cableCoreById[operation.cableTypeId]
                    ?: throw BackupIntegrityException("Operation has no cable type: ${operation.uuid}")
                val cableTypeId = cableIds[core]
                    ?: throw BackupIntegrityException("Unknown cable type: $core")
                val existing = operationDao.getByUuid(operation.uuid)
                if (existing != null && !overwrite) continue
                operationDao.upsert(
                    operation.copy(
                        id = existing?.id ?: 0L,
                        workdayId = workdayId,
                        cableTypeId = cableTypeId,
                    ).toEntity(),
                )
                importedOperations++
            }
            // Totals are derived from stored rows, never from the file.
            workdayIds.values.forEach { workdayDao.recomputeTotal(it) }

            val receiptIds = HashMap<String, Long>()
            var importedReceipts = 0
            for (receipt in data.pettyCashReceipts) {
                val existing = pettyCashReceiptDao.getByUuid(receipt.uuid)
                if (existing != null && !overwrite) {
                    receiptIds[receipt.uuid] = existing.id
                    continue
                }
                val now = System.currentTimeMillis()
                val savedId = pettyCashReceiptDao.upsert(
                    PettyCashReceiptEntity(
                        id = existing?.id ?: 0L,
                        uuid = receipt.uuid,
                        dateEpochDay = receipt.dateEpochDay,
                        amountToman = receipt.amountToman,
                        description = receipt.description,
                        createdAt = receipt.createdAtEpochMilli.takeIf { it > 0L } ?: existing?.createdAt ?: now,
                        updatedAt = receipt.updatedAtEpochMilli.takeIf { it > 0L } ?: now,
                    ),
                )
                receiptIds[receipt.uuid] = existing?.id ?: savedId
                if (existing == null) importedReceipts++
            }

            val normalizedExpenseIds = HashMap<String, Long>()
            var importedFinancialExpenses = 0
            for (expense in data.financialExpenses) {
                val existing = financialExpenseDao.getByUuid(expense.uuid)
                if (existing != null && !overwrite) {
                    normalizedExpenseIds[expense.uuid] = existing.id
                    continue
                }
                val now = System.currentTimeMillis()
                val entity = FinancialExpenseEntity().apply {
                    id = existing?.id ?: 0L
                    uuid = expense.uuid
                    dateEpochDay = expense.dateEpochDay
                    amountToman = expense.amountToman
                    description = expense.description
                    invoiceNumber = expense.invoiceNumber
                    status = expense.status.name
                    createdAt = expense.createdAtEpochMilli.takeIf { it > 0L } ?: existing?.createdAt ?: now
                    updatedAt = expense.updatedAtEpochMilli.takeIf { it > 0L } ?: now
                }
                val savedId = financialExpenseDao.upsert(entity)
                normalizedExpenseIds[expense.uuid] = existing?.id ?: savedId
                if (existing == null) importedFinancialExpenses++
            }

            val normalizedCaseIds = HashMap<String, Long>()
            val caseUuidByDataId = data.submissionCases.associate { it.id to it.uuid }
            val expenseUuidByDataId = data.financialExpenses.associate { it.id to it.uuid }
            var importedCases = 0
            for (submissionCase in data.submissionCases) {
                val existing = expenseSubmissionDao.getCaseByUuid(submissionCase.uuid)
                if (existing != null && !overwrite) {
                    normalizedCaseIds[submissionCase.uuid] = existing.id
                    continue
                }
                val savedId = expenseSubmissionDao.upsertCase(
                    ExpenseSubmissionCaseEntity(
                        id = existing?.id ?: 0L,
                        uuid = submissionCase.uuid,
                        createdAt = submissionCase.createdAtEpochMilli,
                        closedAt = submissionCase.closedAtEpochMilli,
                        status = submissionCase.status.name,
                    ),
                )
                normalizedCaseIds[submissionCase.uuid] = existing?.id ?: savedId
                if (existing == null) importedCases++
            }

            for (submissionCase in data.submissionCases) {
                val localCaseId = normalizedCaseIds[submissionCase.uuid]
                    ?: throw BackupIntegrityException("Unknown submission case: ${submissionCase.uuid}")
                submissionCase.expenseIds.forEach { dataExpenseId ->
                    val expenseUuid = expenseUuidByDataId[dataExpenseId]
                        ?: throw BackupIntegrityException("Unknown submission expense id: $dataExpenseId")
                    val localExpenseId = normalizedExpenseIds[expenseUuid]
                        ?: throw BackupIntegrityException("Unknown submission expense: $expenseUuid")
                    if (expenseSubmissionDao.getItem(localCaseId, localExpenseId) == null) {
                        expenseSubmissionDao.insertItems(
                            listOf(
                                ExpenseSubmissionItemEntity(
                                    caseId = localCaseId,
                                    expenseId = localExpenseId,
                                    createdAt = submissionCase.createdAtEpochMilli,
                                ),
                            ),
                        )
                    }
                }
            }

            var importedAttempts = 0
            for (attempt in data.submissionAttempts) {
                val caseUuid = caseUuidByDataId[attempt.caseId]
                    ?: throw BackupIntegrityException("Submission attempt has no case: ${attempt.uuid}")
                val expenseUuid = expenseUuidByDataId[attempt.expenseId]
                    ?: throw BackupIntegrityException("Submission attempt has no expense: ${attempt.uuid}")
                val localCaseId = normalizedCaseIds[caseUuid]
                    ?: throw BackupIntegrityException("Unknown submission case: $caseUuid")
                val localExpenseId = normalizedExpenseIds[expenseUuid]
                    ?: throw BackupIntegrityException("Unknown submission expense: $expenseUuid")
                if (expenseSubmissionDao.getAttemptByUuid(attempt.uuid) == null) {
                    expenseSubmissionDao.insertAttempts(
                        listOf(
                            ExpenseSubmissionAttemptEntity(
                                uuid = attempt.uuid,
                                caseId = localCaseId,
                                expenseId = localExpenseId,
                                submittedAt = attempt.submittedAtEpochMilli,
                                decidedAt = attempt.decidedAtEpochMilli,
                                decision = attempt.decision?.name,
                            ),
                        ),
                    )
                    importedAttempts++
                }
            }

            // Backups are data imports, not evidence of a current company submission.
            // Reset every local expense and discard all imported/legacy submission history.
            financialExpenseDao.resetAllToReady()
            expenseSubmissionDao.deleteAllItems()
            expenseSubmissionDao.deleteAllAttempts()
            expenseSubmissionDao.deleteAllCases()

            val remappedDefaultProjectId = data.settings.defaultProjectId?.let { incomingId ->
                val uuid = projectUuidById[incomingId]
                    ?: throw BackupIntegrityException("Unknown default project id: $incomingId")
                projectIds[uuid] ?: throw BackupIntegrityException("Unknown default project: $uuid")
            }
            val restoredSettings = data.settings.copy(defaultProjectId = remappedDefaultProjectId).toEntities()
            if (overwrite) {
                settingDao.deleteAll()
                restoredSettings.forEach { settingDao.upsert(it) }
            } else {
                // ADD_ONLY keeps existing preferences, but fills missing settings and
                // restores the operator identity when the local value is still blank.
                restoredSettings.forEach { incoming ->
                    val existing = settingDao.get(incoming.key)
                    if (existing == null ||
                        (incoming.key == "operator_name" && existing.value.isBlank() && incoming.value.isNotBlank())
                    ) settingDao.upsert(incoming)
                }
            }
            BackupCounts(
                projects = data.projects.size,
                workdays = data.workdays.size,
                operations = importedOperations,
                cableTypes = data.cableTypes.size,
                categories = 0,
                expenses = 0,
                companyPayments = 0,
                pettyCashReceipts = importedReceipts,
                financialExpenses = importedFinancialExpenses,
                submissionCases = importedCases,
                submissionAttempts = importedAttempts,
            )
        }
}
