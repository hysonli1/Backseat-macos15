package dev.backseat.android.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Backseat Mac 端的唯一协议层。
 *
 * 所有 Mac HTTP 请求都应经过这里，UI / feature 层只调用方法、不拼 URL。
 * 现有接口：
 * - 配对与状态：pair / state / mode
 * - 语音：startMic / sendMicChunk / endMic
 * - 按键与文字：key / prompt / input / setInput
 * - 指针：mouse / scroll / click
 * - 目标 App：apps / setTarget
 * - 审批：approval
 */
class BackseatApi(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .connectionPool(ConnectionPool(5, 25, TimeUnit.SECONDS))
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
                        throw ApiException(
                            message = json.optString("error").ifBlank { "HTTP ${response.code}" },
                            statusCode = response.code,
                        )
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

    private suspend fun getJson(
        host: String,
        port: Int,
        path: String,
        token: String,
        query: Map<String, String> = emptyMap(),
        timeoutSeconds: Int = 12,
    ): JSONObject = execute(
        Request.Builder()
            .url(url(host, port, path, query))
            .header("x-backseat-token", token)
            .get()
            .build(),
        timeoutSeconds,
    )

    private suspend fun postJson(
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

    suspend fun pair(host: String, port: Int, code: String): PairResult {
        val json = postJson(host, port, "/pair", null, JSONObject().put("code", code), 10)
        val token = json.optString("token")
        if (token.isBlank()) throw ApiException("Mac 没有返回 token")
        val hosts = buildList {
            val array = json.optJSONArray("hosts")
            if (array != null) {
                for (i in 0 until array.length()) array.optString(i).takeIf { it.isNotBlank() }?.let(::add)
            }
        }
        return PairResult(
            token = token,
            hosts = hosts,
            port = json.optInt("port", port),
            name = json.optString("name"),
        )
    }

    suspend fun state(host: String, port: Int, token: String): MacState {
        val json = getJson(host, port, "/api/state", token, mapOf("since" to "-1", "wait" to "0"), 8)
        return parseState(json)
    }

    suspend fun setMode(host: String, port: Int, token: String, remote: Boolean) {
        postJson(host, port, "/api/mode", token, JSONObject().put("remote", remote), 6)
    }

    suspend fun startMic(host: String, port: Int, token: String, id: String): String {
        val json = postJson(host, port, "/api/mic/start", token, JSONObject().put("id", id), 15)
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
    ): MicResult {
        val json = postJson(
            host, port, "/api/mic/end", token,
            JSONObject()
                .put("id", id)
                .put("lastSeq", lastSeq)
                .put("submit", submit)
                .put("cancel", cancel),
            20,
        )
        return MicResult(
            text = json.optString("text"),
            engine = json.optString("engine"),
            target = json.optString("target"),
        )
    }

    suspend fun key(host: String, port: Int, token: String, key: String, count: Int = 1) {
        postJson(host, port, "/api/key", token, JSONObject().put("key", key).put("count", count), 6)
    }

    suspend fun prompt(
        host: String,
        port: Int,
        token: String,
        text: String,
        submit: Boolean = false,
        sendKey: String = "enter",
    ) {
        postJson(
            host, port, "/api/prompt", token,
            JSONObject().put("text", text).put("submit", submit).put("sendKey", sendKey),
            8,
        )
    }

    suspend fun input(host: String, port: Int, token: String): InputState {
        val json = getJson(host, port, "/api/input", token, timeoutSeconds = 6)
        val rawCursor = json.optInt("cursor", -1)
        return InputState(
            ok = json.optBoolean("ok"),
            text = json.optString("text"),
            cursor = if (rawCursor >= 0) rawCursor else null,
        )
    }

    suspend fun setInput(
        host: String,
        port: Int,
        token: String,
        text: String,
        submit: Boolean = false,
        sendKey: String = "enter",
        cursor: Int? = null,
        baseText: String? = null,
        force: Boolean = false,
    ): InputWriteResult {
        val body = JSONObject().put("text", text).put("submit", submit).put("sendKey", sendKey)
        if (cursor != null && cursor >= 0) {
            body.put("cursor", cursor)
        }
        if (baseText != null) {
            body.put("baseText", baseText)
        }
        if (force) {
            body.put("force", true)
        }
        val json = postJson(
            host, port, "/api/input", token,
            body,
            8,
        )
        return parseInputWriteResult(json)
    }

    /** 仅移动 Mac 当前输入框光标（增量接口；旧版 Mac 返回 404 时由调用方静默忽略）。 */
    suspend fun setInputCursor(
        host: String,
        port: Int,
        token: String,
        offset: Int,
        length: Int? = null,
    ) {
        val body = JSONObject().put("offset", offset.coerceAtLeast(0))
        if (length != null && length >= 0) {
            body.put("length", length)
        }
        postJson(host, port, "/api/input/cursor", token, body, 4)
    }

    /** 仅撤回最近一轮语音输入（Mac 增量接口；旧版 Mac 会返回 404，由 ViewModel 降级处理）。 */
    suspend fun undoInput(host: String, port: Int, token: String): UndoResult {
        val json = postJson(host, port, "/api/input/undo", token, JSONObject(), 8)
        return UndoResult(
            ok = json.optBoolean("ok", true),
            mode = json.optString("mode"),
            note = json.optString("note"),
        )
    }

    suspend fun mouse(host: String, port: Int, token: String, dx: Int, dy: Int) {
        postJson(host, port, "/api/mouse", token, JSONObject().put("dx", dx).put("dy", dy), 4)
    }

    suspend fun scroll(host: String, port: Int, token: String, dx: Int = 0, dy: Int) {
        postJson(host, port, "/api/scroll", token, JSONObject().put("dx", dx).put("dy", dy), 4)
    }

    suspend fun click(host: String, port: Int, token: String, right: Boolean = false, state: Int = 1) {
        postJson(
            host, port, "/api/click", token,
            JSONObject().put("button", if (right) "right" else "left").put("state", state),
            4,
        )
    }

    suspend fun apps(host: String, port: Int, token: String): AppsResult {
        val json = getJson(host, port, "/api/apps", token, timeoutSeconds = 6)
        val list = buildList {
            val array = json.optJSONArray("apps")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(MacApp(item.optString("name"), item.optString("bundle")))
                }
            }
        }
        return AppsResult(list, json.optString("target"))
    }

    suspend fun setTarget(host: String, port: Int, token: String, bundle: String) {
        postJson(host, port, "/api/target", token, JSONObject().put("bundle", bundle), 6)
    }

    suspend fun approval(host: String, port: Int, token: String, id: String, decision: String) {
        postJson(host, port, "/api/approval", token, JSONObject().put("id", id).put("decision", decision), 8)
    }

    suspend fun log(host: String, port: Int, token: String, text: String) {
        postJson(host, port, "/api/log", token, JSONObject().put("text", text), 4)
    }

    private fun parseState(json: JSONObject): MacState {
        val pending = buildList {
            val array = json.optJSONArray("pending")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        PendingApproval(
                            id = item.optString("id"),
                            tool = item.optString("tool"),
                            title = item.optString("title"),
                            detail = item.optString("detail"),
                            project = item.optString("project"),
                            ts = item.optString("ts"),
                        ),
                    )
                }
            }
        }
        val events = buildList {
            val array = json.optJSONArray("events")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        MacEvent(
                            id = item.optInt("id"),
                            kind = item.optString("kind"),
                            title = item.optString("title"),
                            body = item.optString("body"),
                            project = item.optString("project"),
                            ts = item.optString("ts"),
                        ),
                    )
                }
            }
        }
        val sessions = buildList {
            val array = json.optJSONArray("sessions")
            if (array != null) {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    add(
                        MacSession(
                            project = item.optString("project"),
                            working = item.optBoolean("working"),
                            since = item.optString("since"),
                        ),
                    )
                }
            }
        }
        return MacState(
            seq = json.optInt("seq"),
            remote = json.optBoolean("remote"),
            frontApp = json.optString("frontApp"),
            submits = json.optInt("submits"),
            pending = pending,
            events = events,
            sessions = sessions,
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val OCTET_MEDIA_TYPE = "application/octet-stream".toMediaType()

        internal fun parseInputWriteResult(json: JSONObject): InputWriteResult {
            val rawCursor = if (json.has("cursor") && !json.isNull("cursor")) json.optInt("cursor", -1) else -1
            // 旧版 Mac 只返回 {"ok": true}，无 applied 字段时按已应用处理（100% 向后兼容）。
            val hasApplied = json.has("applied") && !json.isNull("applied")
            val applied = if (hasApplied) json.optBoolean("applied", true) else true
            val conflict = json.optBoolean("conflict", false)
            val verified = json.optBoolean("verified", false)
            val readable = json.optBoolean("readable", false)
            val error = if (json.has("error") && !json.isNull("error")) {
                json.optString("error").takeIf { it.isNotBlank() }
            } else {
                null
            }
            return InputWriteResult(
                ok = json.optBoolean("ok", true),
                applied = applied,
                conflict = conflict,
                verified = verified,
                readable = readable,
                text = if (json.has("text") && !json.isNull("text")) json.optString("text") else "",
                cursor = if (rawCursor >= 0) rawCursor else null,
                error = error,
                note = if (json.has("note") && !json.isNull("note")) json.optString("note") else "",
            )
        }
    }
}
