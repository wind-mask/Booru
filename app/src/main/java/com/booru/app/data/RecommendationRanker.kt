package com.booru.app.data

import com.booru.app.RemoteMedia
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.min

/**
 * 端侧推荐精排器：结合多 Tag 兴趣叠加分、站内归一化质量分与时间新鲜度对候选帖子重排。
 */
object RecommendationRanker {

    /**
     * 不同召回流使用的精排权重配置。
     */
    enum class RankingProfile(
        val interestWeight: Float,
        val qualityWeight: Float,
        val freshnessWeight: Float
    ) {
        /** 兴趣标签召回流：偏重多 Tag 口味匹配，兼顾站内质量。 */
        INTEREST_STREAM(0.62f, 0.28f, 0.10f),
        /** 常规发现流：兼顾兴趣贴合度与全站高分精品。 */
        DISCOVERY_STREAM(0.45f, 0.40f, 0.15f)
    }

    private const val NEGATIVE_SCORE_PENALTY_FACTOR = 0.8f
    private const val NEGATIVE_QUALITY_PENALTY = -0.25f
    private const val NEUTRAL_QUALITY_SCORE = 0.5f
    private const val NEUTRAL_FRESHNESS_SCORE = 0.5f
    private const val FRESHNESS_HALF_SCALE_DAYS = 30.0
    private const val MS_PER_DAY = 86_400_000.0

    /**
     * 计算单条媒体的多 Tag 兴趣叠加得分（含正负反馈）。
     */
    fun computeInterestScore(media: RemoteMedia, interestScores: Map<String, Float>): Float {
        if (interestScores.isEmpty()) return 0f
        val tags = media.tagList
        if (tags.isEmpty()) return 0f

        val seen = HashSet<String>(tags.size)
        var posSum = 0.0
        var negSum = 0.0
        for (rawTag in tags) {
            val tag = TagClassifier.normalizeTag(rawTag)
            if (tag.isEmpty() || !seen.add(tag)) continue
            val weight = interestScores[tag] ?: continue
            if (weight > 0f) {
                posSum += weight
            } else if (weight < 0f) {
                negSum += -weight
            }
        }

        val posScore = if (posSum > 0.0) (1.0 - exp(-posSum / 1.4)).toFloat() else 0f
        val negPenalty = if (negSum > 0.0) min(1.0f, negSum.toFloat() * NEGATIVE_SCORE_PENALTY_FACTOR) else 0f
        return posScore - negPenalty
    }

    /**
     * 按图站来源分别对数归一化 `score`，避免不同站点评分量级差异导致低分大站碾压高分小站。
     */
    fun computeNormalizedQualityBySource(items: List<RemoteMedia>): Map<String, Float> {
        if (items.isEmpty()) return emptyMap()
        val bySource = items.groupBy { (it.sourceId.ifBlank { it.source }).lowercase().trim() }
        val result = HashMap<String, Float>(items.size)

        for ((_, group) in bySource) {
            val maxLog = group.maxOfOrNull { if (it.score > 0) ln(1.0 + it.score) else 0.0 } ?: 0.0
            for (item in group) {
                val normalized = when {
                    item.score < 0 -> NEGATIVE_QUALITY_PENALTY
                    maxLog <= 0.0 -> NEUTRAL_QUALITY_SCORE
                    else -> (ln(1.0 + item.score) / maxLog).toFloat().coerceIn(0f, 1f)
                }
                result[item.mediaKey] = normalized
            }
        }
        return result
    }

    /**
     * 计算帖子发布时间新鲜度（无时间戳时返回中性分）。
     */
    fun computeFreshnessScore(createdAtMs: Long, nowMs: Long = System.currentTimeMillis()): Float {
        if (createdAtMs <= 0L) return NEUTRAL_FRESHNESS_SCORE
        val ageDays = (nowMs - createdAtMs).coerceAtLeast(0L) / MS_PER_DAY
        return (1.0 / (1.0 + ageDays / FRESHNESS_HALF_SCALE_DAYS)).toFloat()
    }

    /**
     * 对同一批次候选结果按综合分降序稳定排序。
     */
    fun rank(
        items: List<RemoteMedia>,
        interestScores: Map<String, Float>,
        profile: RankingProfile,
        nowMs: Long = System.currentTimeMillis()
    ): List<RemoteMedia> {
        if (items.size <= 1) return items
        val qualityMap = computeNormalizedQualityBySource(items)
        return items.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<RemoteMedia>> { (_, media) ->
                    val interest = computeInterestScore(media, interestScores)
                    val quality = qualityMap[media.mediaKey] ?: NEUTRAL_QUALITY_SCORE
                    val freshness = computeFreshnessScore(media.createdAt, nowMs)
                    profile.interestWeight * interest +
                        profile.qualityWeight * quality +
                        profile.freshnessWeight * freshness
                }.thenBy { it.index }
            )
            .map { it.value }
    }
}
