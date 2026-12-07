package me.bubblespark.tidilo.parser

/** Request-scoped transport: never changes process networking or persistent Wi-Fi preferences. */
interface ArticleNetwork {
    val scopeKey: String
    suspend fun fetch(url: String): ArticleResponse
}

data class ArticleResponse(val url: String, val status: Int, val bytes: ByteArray, val contentType: String?)

class ArticleHttpFailure(val code: Int) : java.io.IOException("Article HTTP $code") {
    val retryable: Boolean get() = code == 408 || code == 429 || code >= 500
}

/** Charset declared in a `Content-Type` header; shared by article and feed transports. */
internal val CHARSET_REGEX = Regex("charset=[\"']?([^;\\s\"']+)", RegexOption.IGNORE_CASE)
