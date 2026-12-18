package com.booru.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HistoryDao {

    @Insert
    suspend fun insert(entry: HistoryEntity)

    @Query("SELECT * FROM history ORDER BY at DESC, id DESC")
    suspend fun recent(): List<HistoryEntity>

    /** 按最新浏览时间去重观察浏览历史记录 */
    @Query(
        """
        SELECT * FROM history
        WHERE id IN (
            SELECT MAX(id) FROM history
            WHERE kind = 'view' AND url != ''
            GROUP BY CASE WHEN mediaKey != '' THEN mediaKey ELSE url END
        )
        ORDER BY at DESC, id DESC
        LIMIT :limit
        """
    )
    fun observeViewedHistory(limit: Int = 500): Flow<List<HistoryEntity>>

    @Query("SELECT mediaKey FROM history WHERE kind = :kind AND at >= :since AND mediaKey != '' GROUP BY mediaKey ORDER BY MAX(at) DESC, mediaKey LIMIT :limit")
    suspend fun recentKeys(kind: String, since: Long, limit: Int): List<String>

    @Query("SELECT COUNT(*) FROM history")
    suspend fun count(): Int

    @Query("DELETE FROM history WHERE kind = 'view' AND (mediaKey = :mediaKey OR (mediaKey = '' AND url = :url))")
    suspend fun deleteViewedEntry(mediaKey: String, url: String)

    @Query("DELETE FROM history WHERE kind = 'view'")
    suspend fun clearViewedHistory()

    @Query("DELETE FROM history WHERE at < :before")
    suspend fun deleteOlderThan(before: Long)

    @Query("DELETE FROM history WHERE id IN (SELECT id FROM history ORDER BY at ASC LIMIT :count)")
    suspend fun deleteOldest(count: Int)

    @Query("DELETE FROM history")
    suspend fun clear()
}
