package app.lyfra.core.data

import app.lyfra.core.data.entity.AppSelfCostEntity
import app.lyfra.core.data.entity.JobRunEntity
import kotlinx.coroutines.flow.Flow

class SelfCostRepository(db: LyfraDatabase) {
    private val dao = db.selfCost()

    suspend fun forDate(date: String): AppSelfCostEntity? = dao.forDate(date)
    suspend fun upsert(row: AppSelfCostEntity) = dao.upsert(row)
    fun observeRecent(days: Int = 7): Flow<List<AppSelfCostEntity>> = dao.observeRecent(days)
    suspend fun recordJobRun(run: JobRunEntity) = dao.insertJobRun(run)
    fun observeJobRunsSince(since: Long): Flow<List<JobRunEntity>> = dao.observeJobRunsSince(since)
    suspend fun pruneJobRuns(before: Long) = dao.deleteJobRunsBefore(before)
}
