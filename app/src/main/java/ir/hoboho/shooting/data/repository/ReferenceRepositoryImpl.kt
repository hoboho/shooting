package ir.hoboho.shooting.data.repository

import ir.hoboho.shooting.core.common.ValidationException
import ir.hoboho.shooting.data.local.CableTypeDao
import ir.hoboho.shooting.data.local.CableTypeEntity
import ir.hoboho.shooting.data.mapper.toDomain
import ir.hoboho.shooting.domain.ValidationField
import ir.hoboho.shooting.domain.ValidationIssue
import ir.hoboho.shooting.domain.model.CableType
import ir.hoboho.shooting.domain.model.ReferenceData
import ir.hoboho.shooting.domain.repository.ReferenceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReferenceRepositoryImpl @Inject constructor(
    private val cableTypeDao: CableTypeDao,
) : ReferenceRepository {

    override fun observeCableTypes(): Flow<List<CableType>> =
        cableTypeDao.observeAll().map { rows -> rows.map { it.toDomain() } }

    override fun observeActiveCableTypes(): Flow<List<CableType>> =
        cableTypeDao.observeActive().map { rows -> rows.map { it.toDomain() } }

    override suspend fun getAllCableTypes(): List<CableType> =
        cableTypeDao.getAll().map { it.toDomain() }

    /** New core counts are rows, not enum values: no schema change needed. */
    override suspend fun addCableType(coreCount: Int): Long {
        if (coreCount <= 0 || cableTypeDao.getByCoreCount(coreCount) != null) {
            throw ValidationException(listOf(ValidationIssue(ValidationField.CABLE_TYPE)))
        }
        val nextSort = cableTypeDao.getAll().maxOfOrNull { it.sortOrder + 1 } ?: 0
        return cableTypeDao.upsert(
            CableTypeEntity(
                coreCount = coreCount,
                label = ReferenceData.cableLabel(coreCount),
                sortOrder = nextSort,
            ),
        )
    }

    override suspend fun setCableTypeActive(id: Long, active: Boolean) {
        // Rows in use are only deactivated, never deleted (FK RESTRICT).
        if (!active && cableTypeDao.usageCount(id) > 0) {
            cableTypeDao.setActive(id, false)
            return
        }
        cableTypeDao.setActive(id, active)
    }


}
