package com.booru.app.data.network

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object BooruHeaders {
    const val BROWSER_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
    const val APP_USER_AGENT = "BooruApp/7.0 (Android; +https://github.com/weekanya/Booru)"

    /** 对伪装浏览器 UA 易触发 Cloudflare 质询的站点，使用标准应用 UA。 */
    private val APP_UA_DOMAINS = listOf(
        "donmai.us",
        "e621.net",
        "e926.net",
        "aibooru.online"
    )

    private val KNOWN_REFERERS = listOf(
        "donmai.us" to "https://danbooru.donmai.us/",
        "gelbooru.com" to "https://gelbooru.com/",
        "rule34.xxx" to "https://rule34.xxx/",
        "realbooru.com" to "https://realbooru.com/",
        "tbib.org" to "https://tbib.org/",
        "safebooru.org" to "https://safebooru.org/",
        "yande.re" to "https://yande.re/",
        "konachan.com" to "https://konachan.com/",
        "konachan.net" to "https://konachan.net/"
    )

    /** 根据目标 URL 域名选择合适的 User-Agent。 */
    fun userAgentFor(url: String, fallback: String = BROWSER_USER_AGENT): String {
        val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return fallback
        return if (APP_UA_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }) {
            APP_USER_AGENT
        } else {
            fallback
        }
    }

    fun refererFor(url: String): String {
        val parsed = url.toHttpUrlOrNull() ?: return ""
        val host = parsed.host.lowercase()
        KNOWN_REFERERS.firstOrNull { (domain, _) -> host == domain || host.endsWith(".$domain") }
            ?.let { return it.second }
        return parsed.newBuilder()
            .encodedPath("/")
            .query(null)
            .fragment(null)
            .username("")
            .password("")
            .build()
            .toString()
    }
}
