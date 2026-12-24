package dev.backseat.android

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class ApiException(message: String) : Exception(message)

data class MacState(
    val frontApp: String,
    val pendingApprovals: Int,
    val remote: Boolean,
)

/**
 * Backseat Mac 端的 HTTP 协议客户端。
 *
 * GET  /api/state       状态 / 前台 App
 * POST /api/mic/start   开始说话，返回 engine = ime | apple
 * POST /api/mic/chunk   原始 16kHz / mono / Int16LE PCM
 * POST /api/mic/end     结束说话
 * POST /api/key         模拟按键
 * POST /api/prompt      把一段文字粘贴到 Mac 前台输入框
 */
class BackseatApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .build(),
) {
    private fun url(host: String, port: Int, path: String, query: Map<String, String> = emptyMap()): HttpUrl {
        val cleanHost = host.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .trimEnd('/')
        val builder = HttpUrl.Builder()
            .scheme("http")
            .host(cleanHost)
            .port(port)
            .encodedPath(path)
        query.forEach { (key, value) -> builder.addQueryParameter(key, value) }
        return builder.build()
    }

    private suspend fun execute(request: Request, timeoutSeconds: Int = 12): JSONObject =
        withContext(Dispatchers.IO) {
            val call = client.newCall(request)
            call.timeout().timeout(timeoutSeconds.toLong(), TimeUnit.SECONDS)
            try {
                call.execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    val json = if (text.isBlank()) JSONObject() else JSONObject(text)
                    if (!response.isSuccessful) {
                        throw ApiException(json.optString("error").ifBlank { "HTTP ${response.code}" })
                    }
                    json
                }
            } catch (e: ApiException) {
                throw e
            } catch (e: SocketTimeoutException) {
                throw ApiException("连接超时")
            } catch (e: IOException) {
                throw ApiException(e.message ?: "网络错误")
            }
        }

    private suspend fun jsonRequest(
        host: String,
        port: Int,
        path: String,
        token: String?,
        body: JSONObject,
        timeoutSeconds: Int = 12,
    ): JSONObject {
        val builder = Request.Builder()
            .url(url(host, port, path))
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
        if (!token.isNullOrEmpty()) builder.header("x-backseat-token", token)
        return execute(builder.build(), timeoutSeconds)
    }

    suspend fun ping(host: String, port: Int): JSONObject {
        return execute(Request.Builder().url(url(host, port, "/ping")).get().build(), 6)
    }

    suspend fun pair(host: String, port: Int, code: String): String {
        val json = jsonRequest(host, port, "/pair", null, JSONObject().put("code", code), 10)
        val token = json.optString("token")
        if (token.isBlank()) throw ApiException("Mac 没有返回 token")
        return token
    }

    suspend fun state(host: String, port: Int, token: String): MacState {
        val json = execute(
            Request.Builder()
                .url(url(host, port, "/api/state", mapOf("since" to "-1", "wait" to "0")))
                .header("x-backseat-token", token)
                .get()
                .build(),
            8,
        )
        return MacState(
            frontApp = json.optString("frontApp"),
            pendingApprovals = json.optJSONArray("pending")?.length() ?: 0,
            remote = json.optBoolean("remote"),
        )
    }

    suspend fun startMic(host: String, port: Int, token: String, id: String): String {
        val json = jsonRequest(
            host, port, "/api/mic/start", token,
            JSONObject().put("id", id),
            timeoutSeconds = 15,
        )
        return json.optString("engine", "apple")
    }

    suspend fun sendMicChunk(host: String, port: Int, token: String, id: String, seq: Int, pcm: ByteArray) {
        val request = Request.Builder()
            .url(url(host, port, "/api/mic/chunk", mapOf("id" to id, "seq" to seq.toString())))
            .header("x-backseat-token", token)
            .post(pcm.toRequestBody(OCTET_MEDIA_TYPE))
            .build()
        execute(request, 8)
    }

    suspend fun endMic(
        host: String,
        port: Int,
        token: String,
        id: String,
        lastSeq: Int,
        submit: Boolean = false,
        cancel: Boolean = false,
    ): String {
        val json = jsonRequest(
            host, port, "/api/mic/end", token,
            JSONObject()
                .put("id", id)
                .put("lastSeq", lastSeq)
                .put("submit", submit)
                .put("cancel", cancel),
            timeoutSeconds = 20,
        )
        return json.optString("text")
    }

    suspend fun key(host: String, port: Int, token: String, key: String, count: Int = 1) {
        jsonRequest(
            host, port, "/api/key", token,
            JSONObject().put("key", key).put("count", count),
            timeoutSeconds = 6,
        )
    }

    suspend fun prompt(host: String, port: Int, token: String, text: String, submit: Boolean = false) {
        jsonRequest(
            host, port, "/api/prompt", token,
            JSONObject().put("text", text).put("submit", submit),
            timeoutSeconds = 8,
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()
    }
}
