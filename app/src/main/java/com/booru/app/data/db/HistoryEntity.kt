package com.booru.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.booru.app.RemoteMedia

@Entity(
    tableName = "history",
    indices = [
        Index(value = ["at"]),
        Index(value = ["kind", "at", "mediaKey"])
    ]
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val kind: String,
    val mediaKey: String = "",
    val url: String = "",
    val preview: String = "",
    val tags: String = "",
    val source: String = "",
    val rating: String = "u",
    val score: Int = 0,
    val query: String = "",
    val at: Long = System.currentTimeMillis()
) {
    companion object {
        const val KIND_VIEW = "view"
        const val KIND_DOWNLOAD = "download"
        const val KIND_SEARCH = "search"

        fun fromMedia(kind: String, media: RemoteMedia) = HistoryEntity(
            kind = kind,
            mediaKey = media.mediaKey,
            url = media.url,
            preview = media.preview.ifBlank { media.sample },
            tags = media.tags,
            source = media.source,
            rating = media.rating,
            score = media.score
        )

        fun search(query: String) = HistoryEntity(kind = KIND_SEARCH, query = query)
    }

    /** 转换为列表和全屏查看器使用的媒体模型 */
    fun toRemoteMedia(): RemoteMedia {
        val hasStructuredKey = mediaKey.isNotBlank() && mediaKey != url && '_' in mediaKey
        val parsedSourceId = if (hasStructuredKey) mediaKey.substringBeforeLast('_') else ""
        val parsedId = if (hasStructuredKey) mediaKey.substringAfterLast('_') else ""
        return RemoteMedia(
            url = url,
            preview = preview.ifBlank { url },
            sample = "",
            tags = tags,
            score = score,
            source = source,
            rating = rating,
            id = parsedId,
            sourceId = parsedSourceId
        )
    }
}
