/**
 * 文件作用：封装对 helper 的状态、事件、token 与 SSE 访问，并统一错误分类。
 */
package com.dshmobile.app.core.net

import com.dshmobile.app.core.model.DshEvent
import com.dshmobile.app.core.model.EventsEnvelope
import com.dshmobile.app.core.model.MachineConfig
import com.dshmobile.app.core.model.StatusEnvelope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import java.util.Base64
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

enum class HelperErrorKind {
    UNAUTHORIZED,
    NOT_FOUND,
    NETWORK,
    TLS,
    SERVER,
    PARSE,
    UNAVAILABLE,
}

class HelperException(
    val kind: HelperErrorKind,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

interface HelperApi {
    suspend fun status(machine: MachineConfig): StatusEnvelope
    suspend fun events(machine: MachineConfig, since: String?): EventsEnvelope
    suspend fun token(machine: MachineConfig, instanceId: String): String
    suspend fun stream(machine: MachineConfig, since: String?, onEvent: (DshEvent) -> Unit)
}

class HttpHelperApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val io: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) : HelperApi {

    override suspend fun status(machine: MachineConfig): StatusEnvelope =
        execute(machine, "v1/status", null) { response ->
            val body = response.body.string()
            try {
                json.decodeFromString(StatusEnvelope.serializer(), body)
            } catch (error: Exception) {
                throw HelperException(HelperErrorKind.PARSE, "helper 返回了无法解析的状态", error)
            }
        }

    override suspend fun events(machine: MachineConfig, since: String?): EventsEnvelope =
        execute(machine, "v1/events", since) { response ->
            val body = response.body.string()
            try {
                json.decodeFromString(EventsEnvelope.serializer(), body)
            } catch (error: Exception) {
                throw HelperException(HelperErrorKind.PARSE, "helper 返回了无法解析的事件", error)
            }
        }

    override suspend fun token(machine: MachineConfig, instanceId: String): String =
        execute(machine, "v1/instances/${encode(instanceId)}/token", null) { response ->
            val body = response.body.string()
            try {
                val element = json.parseToJsonElement(body)
                val url = element.jsonObject["url"]?.jsonPrimitive?.content
                if (url.isNullOrBlank()) throw HelperException(HelperErrorKind.PARSE, "helper 未返回 token URL")
                url
            } catch (error: HelperException) {
                throw error
            } catch (error: Exception) {
                throw HelperException(HelperErrorKind.PARSE, "helper 返回了无法解析的 token", error)
            }
        }

    override suspend fun stream(machine: MachineConfig, since: String?, onEvent: (DshEvent) -> Unit) {
        val url = url(machine, "v1/stream", since)
            ?: throw HelperException(HelperErrorKind.NETWORK, "机器地址无效")
        val request = Request.Builder()
            .url(url)
            .apply { authHeaders(machine).forEach { (name, value) -> header(name, value) } }
            .header("Accept", "text/event-stream")
            .build()
        // helper 每 15 秒发送一次心跳；120 秒收不到任何数据说明连接已经失效，
        // 让读取超时触发重连，避免后台长连接悄悄卡死。
        val streamClient = client.newBuilder()
            .readTimeout(120, TimeUnit.SECONDS)
            .build()
        val call = streamClient.newCall(request)
        val job = currentCoroutineContext()[Job]
        val cancelHandle = job?.invokeOnCompletion { call.cancel() }
        try {
            withContext(io) {
                val response = try {
                    call.execute()
                } catch (error: IOException) {
                    if (!currentCoroutineContext().isActive) throw CancellationException("stream cancelled")
                    throw networkError(error)
                }
                response.use {
                    if (!response.isSuccessful) throw httpError(response.code)
                    val source = response.body.source()
                    val parser = SseParser { frame ->
                        if (frame.event == "dsh" || frame.event == null) {
                            try {
                                onEvent(json.decodeFromString(DshEvent.serializer(), frame.data))
                            } catch (error: Exception) {
                                // One malformed event must not break the stream.
                            }
                        }
                    }
                    while (currentCoroutineContext().isActive) {
                        val line = source.readUtf8Line() ?: break
                        parser.accept(line)
                    }
                    parser.finish()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: HelperException) {
            throw error
        } catch (error: IOException) {
            throw networkError(error)
        } finally {
            cancelHandle?.dispose()
        }
    }

    private suspend fun <T> execute(
        machine: MachineConfig,
        path: String,
        since: String?,
        parse: (Response) -> T,
    ): T {
        val url = url(machine, path, since)
            ?: throw HelperException(HelperErrorKind.NETWORK, "机器地址无效")
        val request = Request.Builder()
            .url(url)
            .apply { authHeaders(machine).forEach { (name, value) -> header(name, value) } }
            .build()
        return withContext(io) {
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw httpError(response.code)
                    parse(response)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: HelperException) {
                throw error
            } catch (error: SSLException) {
                throw HelperException(HelperErrorKind.TLS, "TLS 证书校验失败", error)
            } catch (error: SocketTimeoutException) {
                throw HelperException(HelperErrorKind.NETWORK, "连接超时", error)
            } catch (error: IOException) {
                throw HelperException(HelperErrorKind.NETWORK, "无法连接 helper", error)
            }
        }
    }

    private fun authHeaders(machine: MachineConfig): Map<String, String> {
        val user = machine.authUser
        val password = machine.authPassword
        return if (!user.isNullOrBlank() && password != null) {
            val token = Base64.getEncoder().encodeToString("$user:$password".toByteArray(Charsets.UTF_8))
            mapOf(
                "Authorization" to "Basic $token",
                "X-DSH-Mobile-Secret" to machine.secret,
            )
        } else {
            mapOf("Authorization" to "Bearer ${machine.secret}")
        }
    }

    private fun url(machine: MachineConfig, path: String, since: String?): HttpUrl? {
        val base = machine.baseUrl.toHttpUrlOrNull() ?: return null
        val builder = base.newBuilder().addPathSegments(path)
        if (!since.isNullOrBlank()) builder.addQueryParameter("since", since)
        return builder.build()
    }

    private fun httpError(code: Int): HelperException = when (code) {
        401 -> HelperException(HelperErrorKind.UNAUTHORIZED, "网关密码或配对密钥不正确，请检查机器设置")
        404 -> HelperException(HelperErrorKind.NOT_FOUND, "helper 找不到机器或实例")
        421 -> HelperException(HelperErrorKind.SERVER, "入口地址与网关配置不一致，请检查公网地址")
        429 -> HelperException(HelperErrorKind.SERVER, "请求过于频繁或入口临时锁定，请稍后重试")
        413 -> HelperException(HelperErrorKind.SERVER, "请求内容过大")
        in 500..599 -> HelperException(HelperErrorKind.SERVER, "网关暂时不可用或正在熔断")
        else -> HelperException(HelperErrorKind.SERVER, "helper 返回 HTTP $code")
    }

    private fun networkError(error: IOException): HelperException = when (error) {
        is SSLException -> HelperException(HelperErrorKind.TLS, "TLS 证书校验失败", error)
        is SocketTimeoutException -> HelperException(HelperErrorKind.NETWORK, "连接超时", error)
        else -> HelperException(HelperErrorKind.NETWORK, "无法连接 helper", error)
    }

    private fun encode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")
}
