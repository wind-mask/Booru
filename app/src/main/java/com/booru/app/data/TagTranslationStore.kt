package com.booru.app.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.booru.app.TagSuggestion
import com.booru.app.data.network.NetworkClient
import com.booru.app.data.network.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Tag 翻译显示模式。
 */
enum class TagTranslationMode(val code: String) {
    /** 跟随界面语言：中文界面启用双语对照，其余语言关闭。 */
    AUTO("auto"),
    /** 双语对照：english (中文)。 */
    BILINGUAL("bilingual"),
    /** 仅显示中文翻译（无翻译时回退原文）。 */
    TRANSLATED_ONLY("translated_only"),
    /** 关闭 Tag 翻译。 */
    OFF("off");

    /** 解析 AUTO 后的实际生效模式。 */
    fun effectiveMode(lang: AppLanguage): TagTranslationMode = when (this) {
        AUTO -> if (lang == AppLanguage.CHINESE) BILINGUAL else OFF
        else -> this
    }

    /** 当前语言下是否需要展示翻译。 */
    fun isActiveFor(lang: AppLanguage): Boolean = effectiveMode(lang) != OFF

    companion object {
        fun fromCode(code: String?): TagTranslationMode =
            entries.find { it.code == code } ?: AUTO
    }
}

/**
 * 词库单条记录。
 */
data class TagTranslationEntry(
    val name: String,
    val cnName: String,
    val category: Int,
    val postCount: Int = 0
)

/**
 * 基于 ffdkj/ffdkj-Danbooru_Tag-Chinese-English-Translation-Table 的本地只读 SQLite Tag 翻译词库。
 */
object TagTranslationStore {
    private const val TAG = "TagTranslationStore"
    private const val DICT_DIR = "tag_dict"
    private const val DICT_FILE = "tag.sqlite"
    private const val TMP_FILE = "tag.sqlite.tmp"
    private const val MEMORY_CACHE_LIMIT = 4096
    private const val PRELOAD_BATCH_SIZE = 400
    private const val DOWNLOAD_BUFFER_SIZE = 32 * 1024

    const val UPSTREAM_REPO_URL = "https://github.com/ffdkj/ffdkj-Danbooru_Tag-Chinese-English-Translation-Table"
    private const val PRIMARY_SQLITE_URL =
        "https://raw.githubusercontent.com/ffdkj/ffdkj-Danbooru_Tag-Chinese-English-Translation-Table/main/tag.sqlite"
    private const val RELEASES_LATEST_URL =
        "https://api.github.com/repos/ffdkj/ffdkj-Danbooru_Tag-Chinese-English-Translation-Table/releases/latest"

    private data class CachedEntry(
        val cnName: String?,
        val category: Int
    )

    private val MISS_ENTRY = CachedEntry(cnName = null, category = -1)

    private val memoryCache: MutableMap<String, CachedEntry> = Collections.synchronizedMap(
        object : LinkedHashMap<String, CachedEntry>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedEntry>?): Boolean =
                size > MEMORY_CACHE_LIMIT
        }
    )

    private val dbLock = ReentrantReadWriteLock()
    private val loadMutex = Mutex()
    private val downloadMutex = Mutex()

    @Volatile
    private var db: SQLiteDatabase? = null

    @Volatile
    private var dictFile: File? = null

    @Volatile
    private var loadedAttempted = false

    var version by mutableIntStateOf(0)
        private set

    var isReady by mutableStateOf(false)
        private set

    var entryCount by mutableIntStateOf(0)
        private set

    var fileSizeBytes by mutableLongStateOf(0L)
        private set

    var updatedAtMillis by mutableLongStateOf(0L)
        private set

    var isDownloading by mutableStateOf(false)
        private set

    var downloadProgress by mutableFloatStateOf(0f)
        private set

    var lastError by mutableStateOf<String?>(null)
        private set

    private val downloadClient by lazy {
        NetworkClient.baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(false)
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.isRedirect) {
                    val location = response.header("Location")
                    val target = location?.let { response.request.url.resolve(it) }
                    if (target == null || !isTrustedDownloadUrl(target.toString())) {
                        response.close()
                        throw IOException("Untrusted dictionary redirect")
                    }
                }
                response
            }
            .build()
    }

    private val PREFIXES = listOf(
        "artist:", "art:", "character:", "char:",
        "copyright:", "series:", "copy:", "meta:", "metadata:"
    )

    fun init(context: Context) {
        val dir = File(context.applicationContext.noBackupFilesDir, DICT_DIR)
        val target = File(dir, DICT_FILE)
        if (dictFile != target) {
            dictFile = target
            loadedAttempted = false
        }
    }

    fun isTrustedDownloadUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        if (!parsed.isHttps) return false
        val host = parsed.host.lowercase()
        return host == "raw.githubusercontent.com" ||
            host == "github.com" ||
            host == "api.github.com" ||
            host == "objects.githubusercontent.com" ||
            host.endsWith(".githubusercontent.com")
    }

    /**
     * 规范化 tag 为词库主键格式（去除站点前缀、转小写、空格转下划线）。
     */
    fun canonicalKey(rawTag: String): String {
        var cleaned = rawTag.trim()
        val lower = cleaned.lowercase()
        for (prefix in PREFIXES) {
            if (lower.startsWith(prefix)) {
                cleaned = cleaned.substring(prefix.length)
                break
            }
        }
        return TagClassifier.normalizeTag(cleaned).replace(' ', '_')
    }

    fun containsCjk(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.HAN) return true
            i += Character.charCount(cp)
        }
        return false
    }

    /**
     * 从内存缓存同步读取中文翻译，供 Compose 无阻塞渲染。
     */
    fun getCachedTranslation(rawTag: String): String? {
        val key = canonicalKey(rawTag)
        if (key.isBlank()) return null
        return memoryCache[key]?.cnName?.takeIf { it.isNotBlank() }
    }

    /**
     * 从内存缓存同步读取分类名（供 TagClassifier 离线回退使用）。
     */
    fun categoryHint(rawTag: String): String {
        val key = canonicalKey(rawTag)
        if (key.isBlank()) return ""
        return categoryToName(memoryCache[key]?.category ?: -1)
    }

    /**
     * 构造展示文本，双语模式固定为 `english (中文)`。
     */
    fun formatDisplayTag(
        rawTag: String,
        displayTag: String,
        lang: AppLanguage,
        mode: TagTranslationMode
    ): String {
        val resolved = resolveDisplayPair(rawTag, displayTag, lang, mode)
        return when {
            resolved.second == null -> resolved.first
            mode.effectiveMode(lang) == TagTranslationMode.TRANSLATED_ONLY -> resolved.second!!
            else -> "${resolved.first} (${resolved.second})"
        }
    }

    /**
     * 返回 `(主显示英文或中文, 括号内附加中文)`，便于 UI 对括号部分做样式弱化。
     * 当 `TRANSLATED_ONLY` 命中翻译时返回 `(中文, null)`；当 `BILINGUAL` 命中翻译时返回 `(displayTag, 中文)`；否则返回 `(displayTag, null)`。
     */
    fun resolveDisplayPair(
        rawTag: String,
        displayTag: String,
        lang: AppLanguage,
        mode: TagTranslationMode
    ): Pair<String, String?> {
        if (!isReady || !mode.isActiveFor(lang)) return displayTag to null
        val cn = getCachedTranslation(rawTag) ?: return displayTag to null
        return when (mode.effectiveMode(lang)) {
            TagTranslationMode.BILINGUAL -> displayTag to cn
            TagTranslationMode.TRANSLATED_ONLY -> cn to null
            else -> displayTag to null
        }
    }

    suspend fun ensureLoaded() {
        if (loadedAttempted && (db != null || dictFile?.exists() != true)) return
        loadMutex.withLock {
            if (loadedAttempted && (db != null || dictFile?.exists() != true)) return
            val target = dictFile ?: return
            val result = withContext(Dispatchers.IO) { openAndInspect(target) }
            loadedAttempted = true
            withContext(Dispatchers.Main) {
                if (result != null) {
                    dbLock.write {
                        val old = db
                        db = result.first
                        old?.close()
                    }
                    entryCount = result.second
                    fileSizeBytes = target.length()
                    updatedAtMillis = target.lastModified()
                    isReady = true
                } else {
                    isReady = false
                    entryCount = 0
                    fileSizeBytes = 0L
                    updatedAtMillis = 0L
                }
                version++
            }
        }
    }

    private fun openAndInspect(file: File): Pair<SQLiteDatabase, Int>? {
        if (!file.exists() || file.length() <= 0L) return null
        return runCatching {
            val opened = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            val count = opened.rawQuery("SELECT COUNT(*) FROM tags", null).use { cursor ->
                if (cursor.moveToFirst()) cursor.getInt(0) else 0
            }
            if (count <= 0) {
                opened.close()
                return@runCatching null
            }
            opened to count
        }.onFailure {
            Log.w(TAG, "Failed to open tag translation database", it)
        }.getOrNull()
    }

    /**
     * 批量预加载一组 tag 的翻译与分类到内存缓存，全部缺失后只触发一次 version 递增。
     */
    suspend fun preload(tags: Collection<String>) {
        if (tags.isEmpty() || !isReady) return
        val missingKeys = tags.asSequence()
            .map { canonicalKey(it) }
            .filter { it.isNotBlank() && !memoryCache.containsKey(it) }
            .distinct()
            .toList()
        if (missingKeys.isEmpty()) return

        val loadedAny = withContext(Dispatchers.IO) {
            dbLock.read {
                val database = db ?: return@read false
                var inserted = false
                for (batch in missingKeys.chunked(PRELOAD_BATCH_SIZE)) {
                    val placeholders = batch.joinToString(",") { "?" }
                    val sql = "SELECT name, cn_name, category FROM tags WHERE name IN ($placeholders)"
                    val found = HashMap<String, CachedEntry>(batch.size)
                    runCatching {
                        database.rawQuery(sql, batch.toTypedArray()).use { cursor ->
                            val nameIdx = cursor.getColumnIndexOrThrow("name")
                            val cnIdx = cursor.getColumnIndexOrThrow("cn_name")
                            val catIdx = cursor.getColumnIndexOrThrow("category")
                            while (cursor.moveToNext()) {
                                val name = cursor.getString(nameIdx)?.lowercase().orEmpty()
                                if (name.isBlank()) continue
                                val cn = cursor.getString(cnIdx)?.trim()?.takeIf { it.isNotEmpty() }
                                val cat = cursor.getInt(catIdx)
                                found[name] = CachedEntry(cnName = cn, category = cat)
                            }
                        }
                    }.onFailure {
                        Log.w(TAG, "Failed to preload tag translations", it)
                    }
                    for (key in batch) {
                        val entry = found[key] ?: MISS_ENTRY
                        memoryCache[key] = entry
                        if (entry !== MISS_ENTRY) inserted = true
                    }
                }
                inserted
            }
        }

        if (loadedAny) {
            withContext(Dispatchers.Main) {
                version++
            }
        }
    }

    /**
     * 按中文翻译关键词反查英文 Danbooru Tag。
     */
    suspend fun searchByChinese(query: String, limit: Int = 15): List<TagSuggestion> {
        val clean = query.trim()
        if (clean.isEmpty() || !isReady) return emptyList()
        return withContext(Dispatchers.IO) {
            dbLock.read {
                val database = db ?: return@read emptyList()
                val escaped = escapeLike(clean)
                val containsPattern = "%$escaped%"
                val prefixPattern = "$escaped%"
                val sql = """
                    SELECT name, cn_name, category, post_count
                    FROM tags
                    WHERE cn_name LIKE ? ESCAPE '\'
                    ORDER BY
                        CASE
                            WHEN cn_name = ? THEN 0
                            WHEN cn_name LIKE ? ESCAPE '\' THEN 1
                            ELSE 2
                        END,
                        post_count DESC
                    LIMIT ?
                """.trimIndent()
                val list = mutableListOf<TagSuggestion>()
                runCatching {
                    database.rawQuery(
                        sql,
                        arrayOf(containsPattern, clean, prefixPattern, limit.coerceIn(1, 50).toString())
                    ).use { cursor ->
                        val nameIdx = cursor.getColumnIndexOrThrow("name")
                        val cnIdx = cursor.getColumnIndexOrThrow("cn_name")
                        val catIdx = cursor.getColumnIndexOrThrow("category")
                        val countIdx = cursor.getColumnIndexOrThrow("post_count")
                        while (cursor.moveToNext()) {
                            val name = cursor.getString(nameIdx)?.trim().orEmpty()
                            val cn = cursor.getString(cnIdx)?.trim().orEmpty()
                            val cat = cursor.getInt(catIdx)
                            val count = cursor.getInt(countIdx)
                            if (name.isBlank()) continue
                            memoryCache[name.lowercase()] = CachedEntry(
                                cnName = cn.ifBlank { null },
                                category = cat
                            )
                            list.add(
                                TagSuggestion(
                                    value = name,
                                    label = if (cn.isNotEmpty()) "$name ($cn)" else name,
                                    count = count,
                                    type = categoryToName(cat)
                                )
                            )
                        }
                    }
                }.onFailure {
                    Log.w(TAG, "Chinese tag search failed", it)
                }
                list
            }
        }
    }

    /**
     * 按需下载或更新词库文件，下载后先校验再原子替换。
     */
    suspend fun downloadOrUpdate(): Result<Int> = downloadMutex.withLock {
        val target = dictFile ?: return@withLock Result.failure(IllegalStateException("TagTranslationStore not initialized"))
        withContext(Dispatchers.Main) {
            isDownloading = true
            downloadProgress = -1f
            lastError = null
        }

        try {
            val result = withContext(Dispatchers.IO) {
                target.parentFile?.mkdirs()
                val tmp = File(target.parentFile, TMP_FILE)
                if (tmp.exists()) tmp.delete()

                val downloaded = runCatching { downloadToFile(PRIMARY_SQLITE_URL, tmp) }
                    .recoverCatching {
                        val releaseUrl = fetchReleaseSqliteUrl()
                            ?: throw it
                        downloadToFile(releaseUrl, tmp)
                    }

                downloaded.getOrThrow()

                val inspected = openAndInspect(tmp)
                    ?: run {
                        tmp.delete()
                        throw IOException("Downloaded SQLite dictionary is invalid or empty")
                    }

                val (newDb, count) = inspected
                dbLock.write {
                    val oldDb = db
                    try {
                        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        oldDb?.close()
                        newDb.close()
                        val reopened = SQLiteDatabase.openDatabase(
                            target.absolutePath,
                            null,
                            SQLiteDatabase.OPEN_READONLY
                        )
                        db = reopened
                    } catch (e: Exception) {
                        runCatching { newDb.close() }
                        if (tmp.exists()) tmp.delete()
                        throw e
                    }
                }
                memoryCache.clear()
                loadedAttempted = true
                count
            }

            withContext(Dispatchers.Main) {
                entryCount = result
                fileSizeBytes = target.length()
                updatedAtMillis = target.lastModified()
                isReady = true
                downloadProgress = 1f
                version++
            }
            Result.success(result)
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            Log.w(TAG, "Failed to download tag dictionary", e)
            withContext(Dispatchers.Main) {
                lastError = e.message ?: e.javaClass.simpleName
            }
            Result.failure(e)
        } finally {
            withContext(Dispatchers.Main) {
                isDownloading = false
            }
        }
    }

    suspend fun deleteDictionary() = downloadMutex.withLock {
        val target = dictFile
        withContext(Dispatchers.IO) {
            dbLock.write {
                runCatching { db?.close() }
                db = null
                target?.let {
                    if (it.exists()) it.delete()
                    val tmp = File(it.parentFile, TMP_FILE)
                    if (tmp.exists()) tmp.delete()
                }
            }
            memoryCache.clear()
            loadedAttempted = false
        }
        withContext(Dispatchers.Main) {
            isReady = false
            entryCount = 0
            fileSizeBytes = 0L
            updatedAtMillis = 0L
            lastError = null
            version++
        }
    }

    private suspend fun fetchReleaseSqliteUrl(): String? {
        val request = Request.Builder()
            .url(RELEASES_LATEST_URL)
            .header("User-Agent", "BooruApp")
            .header("Accept", "application/vnd.github.v3+json")
            .build()
        return downloadClient.newCall(request).await().use { response ->
            if (!response.isSuccessful) return@use null
            val body = response.body?.string() ?: return@use null
            val json = JSONObject(body)
            val assets = json.optJSONArray("assets") ?: return@use null
            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "").trim()
                if (name.equals(DICT_FILE, ignoreCase = true) && isTrustedDownloadUrl(url)) {
                    return@use url
                }
            }
            null
        }
    }

    private suspend fun downloadToFile(url: String, dest: File) {
        if (!isTrustedDownloadUrl(url)) throw IOException("Untrusted dictionary URL")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "BooruApp")
            .build()
        downloadClient.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} downloading dictionary")
            val body = response.body ?: throw IOException("Empty dictionary response")
            val total = body.contentLength()
            var readTotal = 0L
            var lastReported = 0L
            val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
            body.byteStream().use { input ->
                FileOutputStream(dest).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        readTotal += read
                        if (total > 0 && readTotal - lastReported >= 64 * 1024) {
                            lastReported = readTotal
                            val progress = (readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                            withContext(Dispatchers.Main) {
                                downloadProgress = progress
                            }
                        }
                    }
                    output.flush()
                }
            }
        }
    }

    private fun escapeLike(input: String): String =
        input.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

    fun categoryToName(category: Int): String = when (category) {
        0 -> "general"
        1 -> "artist"
        3 -> "copyright"
        4 -> "character"
        5 -> "meta"
        else -> ""
    }

    /**
     * 供单元测试注入测试数据或重置状态使用。
     */
    internal fun resetForTest(ready: Boolean = false) {
        dbLock.write {
            runCatching { db?.close() }
            db = null
        }
        memoryCache.clear()
        loadedAttempted = false
        isReady = ready
        entryCount = 0
        fileSizeBytes = 0L
        updatedAtMillis = 0L
        lastError = null
    }

    internal fun putCacheEntryForTest(rawTag: String, cnName: String?, category: Int = 0) {
        val key = canonicalKey(rawTag)
        if (key.isNotBlank()) {
            memoryCache[key] = CachedEntry(cnName = cnName, category = category)
            isReady = true
        }
    }
}
