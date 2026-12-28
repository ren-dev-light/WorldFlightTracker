package com.ren.worldflighttracker.data

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection

/**
 * Low-level HTTPS transport & string-aware balanced JSON extractor for BYOK AI speech/translation providers.
 */
internal object AiHttpTransport {

    /**
     * Extracts the first valid balanced JSON object (`{...}`) or array (`[...]`) from [raw],
     * tracking double-quoted strings and `\` escapes so leading bracket tags (e.g. `[static]`),
     * brackets inside string literals, and trailing comments (e.g. `// {end}`) never corrupt extraction.
     */
    fun extractBalancedJsonPayload(raw: String): String {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```JSON")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (stripped.isEmpty()) return ""

        for (startIdx in stripped.indices) {
            val openCh = stripped[startIdx]
            if (openCh != '{' && openCh != '[') continue
            if (!looksLikeJsonContainerStart(stripped, startIdx, openCh)) continue

            val endIdx = findBalancedContainerEnd(stripped, startIdx)
            if (endIdx > startIdx) {
                return stripped.substring(startIdx, endIdx + 1).trim()
            }
        }
        return ""
    }

    private fun looksLikeJsonContainerStart(text: String, startIdx: Int, openCh: Char): Boolean {
        var idx = startIdx + 1
        while (idx < text.length && text[idx].isWhitespace()) idx++
        if (idx >= text.length) return false
        val firstInner = text[idx]
        return if (openCh == '{') {
            firstInner == '}' || firstInner == '"'
        } else {
            firstInner == ']' ||
                firstInner == '{' ||
                firstInner == '[' ||
                firstInner == '"' ||
                firstInner == '-' ||
                firstInner.isDigit() ||
                text.startsWith("true", idx) ||
                text.startsWith("false", idx) ||
                text.startsWith("null", idx)
        }
    }

    private fun findBalancedContainerEnd(text: String, startIdx: Int): Int {
        val stack = ArrayDeque<Char>(8)
        var inString = false
        var escaped = false

        for (idx in startIdx until text.length) {
            val ch = text[idx]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }

            when (ch) {
                '"' -> inString = true
                '{' -> stack.addLast('}')
                '[' -> stack.addLast(']')
                '}', ']' -> {
                    if (stack.isEmpty() || stack.removeLast() != ch) {
                        return -1
                    }
                    if (stack.isEmpty()) {
                        return idx
                    }
                }
            }
        }
        return -1
    }

    private fun formatHttpError(code: Int, body: String, conn: HttpsURLConnection): String {
        val detail = body.ifBlank {
            runCatching { conn.responseMessage.orEmpty() }.getOrDefault("")
        }.take(600)
        return "HTTP $code: $detail"
    }

    fun getHttps(
        urlStr: String,
        headers: Map<String, String>
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpsURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4_000
            readTimeout = 5_000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException(formatHttpError(code, body, conn))
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    fun postJsonHttps(
        urlStr: String,
        jsonBody: String,
        headers: Map<String, String>,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 14_000
    ): String {
        val conn = (URL(urlStr).openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return try {
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException(formatHttpError(code, body, conn))
            }
            body
        } finally {
            conn.disconnect()
        }
    }

    fun postMultipartAudioHttps(
        urlStr: String,
        bearerKey: String,
        model: String,
        promptHint: String,
        wavBytes: ByteArray
    ): String {
        val boundary = "----WftAtcBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val conn = (URL(urlStr).openConnection() as HttpsURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 12_000
            readTimeout = 22_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $bearerKey")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        return try {
            val bos = ByteArrayOutputStream()
            DataOutputStream(bos).use { out ->
                fun writeField(name: String, value: String) {
                    out.writeBytes("--$boundary\r\n")
                    out.writeBytes("Content-Disposition: form-data; name=\"$name\"\r\n\r\n")
                    out.write(value.toByteArray(Charsets.UTF_8))
                    out.writeBytes("\r\n")
                }
                writeField("model", model)
                writeField("language", "en")
                writeField("prompt", promptHint)

                out.writeBytes("--$boundary\r\n")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"atc.wav\"\r\n")
                out.writeBytes("Content-Type: audio/wav\r\n\r\n")
                out.write(wavBytes)
                out.writeBytes("\r\n--$boundary--\r\n")
            }
            conn.outputStream.use { it.write(bos.toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException(formatHttpError(code, body, conn))
            }
            body
        } finally {
            conn.disconnect()
        }
    }
}
