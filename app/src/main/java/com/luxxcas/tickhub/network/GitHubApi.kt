package com.luxxcas.tickhub.network

import com.luxxcas.tickhub.data.ErrorBody
import com.luxxcas.tickhub.BuildConfig
import com.luxxcas.tickhub.data.DeviceCodeResponse
import com.luxxcas.tickhub.data.GhRepo
import com.luxxcas.tickhub.data.GhUser
import com.luxxcas.tickhub.data.GhWorkflow
import com.luxxcas.tickhub.data.GhWorkflowList
import com.luxxcas.tickhub.data.RepoItem
import com.luxxcas.tickhub.data.TokenResponse
import com.luxxcas.tickhub.data.WorkflowItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

sealed class ApiResult<out T> {
    data class Success<T>(val data: T) : ApiResult<T>()
    data class Error(
        val message: String,
        val code: Int? = null,
        /** True only when GitHub actually reports an exhausted rate limit.
         *  A plain 403 is usually a permission error and must not be shown as
         *  "wait and retry". */
        val rateLimited: Boolean = false,
        /** Untranslated key/args so the UI can re-translate after a language
         *  switch. message stays as a fallback for server-provided text. */
        val errorKey: String? = null,
        val errorArgs: List<String> = emptyList()
    ) : ApiResult<Nothing>() {
        val isUnauthorized: Boolean get() = code == 401
        val isRateLimited: Boolean get() = rateLimited || code == 429
        val isPermissionDenied: Boolean get() = code == 403 && !rateLimited
        val isServerError: Boolean get() = code != null && code >= 500
    }
}

/**
 * 403 限流判定的纯函数（JVM 可单测）：429 一律算限流；403 只在明确的
 * X-RateLimit-Remaining=0 / Retry-After / 二级限流文案时才算限流，
 * 普通 403 是权限错误，不能误报成“访问频率受限，请稍后再试”。
 */
fun isRateLimitedError(
    code: Int?,
    rateRemaining: String?,
    retryAfter: String?,
    message: String?
): Boolean {
    if (code == 429) return true
    if (code != 403) return false
    if (rateRemaining == "0") return true
    if (!retryAfter.isNullOrBlank()) return true
    val text = message.orEmpty()
    return text.contains("secondary rate limit", ignoreCase = true) ||
        text.contains("rate limit exceeded", ignoreCase = true)
}

/**
 * 设备码轮询的终态错误码纯函数（JVM 可单测）：这些错误不会随重试自行恢复，
 * 必须立即停止轮询并提示用户；null/空串/未知码均按可重试处理。
 */
fun tokenPollTerminal(error: String?): Boolean = when (error?.trim()?.lowercase()) {
    "expired_token", "expired",
    "access_denied",
    "invalid_client",
    "unsupported_grant_type",
    "incorrect_client_credentials",
    "device_flow_disabled" -> true
    else -> false
}

/**
 * 设备码轮询终态错误码 ->  user-facing 中文文案的纯函数（JVM 可单测）。
 * 与 [tokenPollTerminal] 的终态集合保持一致：同一机器码只对应一条提示，
 * 未知码统一走可重试的兜底文案，避免把配置错误误报成授权被拒。
 */
fun terminalPollMessage(error: String?): String = when (error?.trim()?.lowercase()) {
    "expired_token", "expired" -> "设备码已过期，请重新发起"
    "access_denied" -> "你拒绝了授权"
    "device_flow_disabled" -> "GitHub 未启用设备码登录，请检查 OAuth App 配置"
    "invalid_client" -> "GitHub Client ID 未配置或无效，请检查 OAuth App 配置"
    "unsupported_grant_type", "incorrect_client_credentials" -> "GitHub 授权配置错误，请检查 Client ID 与 Secret"
    else -> "授权失败，请重试"
}

class GitHubApi {

    companion object {
        // One process-wide client: shared connection pool / TLS sessions across
        // all GitHubApi instances (VM, DispatchEngine, RunTrackerWorker polls).
        private val SHARED_CLIENT: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                // GET scans previously died on one transient IOException/5xx.
                // Retry idempotent reads only; dispatch POST has its own logic.
                .addInterceptor(Interceptor { chain ->
                    val request = chain.request()
                    if (request.method != "GET") return@Interceptor chain.proceed(request)
                    var lastError: IOException? = null
                    var response: Response? = null
                    for (attempt in 0..2) {
                        try {
                            response = chain.proceed(request)
                            val code = response.code
                            if (code !in setOf(429, 500, 502, 503, 504) || attempt == 2) {
                                return@Interceptor response
                            }
                            response.close()
                        } catch (e: IOException) {
                            lastError = e
                            if (attempt == 2) throw e
                        }
                        try {
                            Thread.sleep(300L * (1L shl attempt))
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                            break
                        }
                    }
                    lastError?.let { throw it }
                    throw IOException("GET retry exhausted")
                })
                .build()
        }

        /** Shared client for non-API downloads such as avatars. */
        fun sharedAvatarClient(): OkHttpClient = SHARED_CLIENT
    }

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    private val client: OkHttpClient get() = SHARED_CLIENT

    private val clientId: String get() = BuildConfig.GITHUB_CLIENT_ID
    private val apiBase = "https://api.github.com"

    fun isClientConfigured(): Boolean = clientId.isNotBlank()

    // ---- Device Flow ----

    suspend fun requestDeviceCode(): ApiResult<DeviceCodeResponse> = withContext(Dispatchers.IO) {
        if (!isClientConfigured()) {
            return@withContext ApiResult.Error("GitHub Client ID 未配置，请先在 OAuth App 注册后重新构建", errorKey = "GitHub Client ID 未配置，请先在 OAuth App 注册后重新构建")
        }
        val body = buildJsonObject {
            put("client_id", clientId)
            put("scope", "repo")
        }.toString()
        postForm("https://github.com/login/device/code", body)?.let { raw ->
            parse<DeviceCodeResponse>(raw).let { result ->
                when (result) {
                    is ApiResult.Success -> {
                        val d = result.data
                        if (!d.error.isNullOrBlank()) {
                            val reason = d.errorDescription ?: d.error
                            ApiResult.Error(reason, errorKey = reason)
                        } else ApiResult.Success(d)
                    }
                    else -> result
                }
            }
        } ?: ApiResult.Error("请求设备码失败：网络不可达", errorKey = "请求设备码失败：网络不可达")
    }

    suspend fun pollToken(deviceCode: String): ApiResult<TokenPoll> = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("client_id", clientId)
            put("device_code", deviceCode)
            put("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
        }.toString()
        val raw = postForm("https://github.com/login/oauth/access_token", body)
            ?: return@withContext ApiResult.Success(TokenPoll.NetworkError)
        when (val parsed = parse<TokenResponse>(raw)) {
            is ApiResult.Error -> parsed
            is ApiResult.Success -> {
                val t = parsed.data
                when (t.error) {
                    null -> if (!t.accessToken.isNullOrBlank()) {
                        ApiResult.Success(TokenPoll.Success(t.accessToken))
                    } else ApiResult.Error("响应缺少 access_token", errorKey = "响应缺少 access_token")
                    "authorization_pending" -> ApiResult.Success(TokenPoll.Pending)
                    "slow_down" -> ApiResult.Success(TokenPoll.SlowDown)
                    "expired", "expired_token" -> ApiResult.Success(TokenPoll.Expired)
                    "access_denied" -> ApiResult.Success(TokenPoll.Denied)
                    // 其余错误（如 invalid_client / device_flow_disabled）保留机器码到
                    // errorKey，供上层用 tokenPollTerminal 判定是否为终态业务错误。
                    else -> ApiResult.Error(t.errorDescription ?: t.error, errorKey = t.error)
                }
            }
        }
    }

    // ---- Authenticated endpoints ----

    suspend fun getCurrentUser(token: String): ApiResult<GhUser> = withContext(Dispatchers.IO) {
        val req = authorized(token, "$apiBase/user").build()
        executeJson(req)
    }

    suspend fun listOwnRepos(token: String): ApiResult<List<RepoItem>> = withContext(Dispatchers.IO) {
        val all = mutableListOf<GhRepo>()
        var page = 1
        while (true) {
            val url = "$apiBase/user/repos?affiliation=owner&per_page=100&page=$page&sort=updated"
            val req = authorized(token, url).build()
            when (val batch = executeJson<List<GhRepo>>(req)) {
                is ApiResult.Error -> return@withContext batch
                is ApiResult.Success -> {
                    all.addAll(batch.data)
                    if (batch.data.size < 100) break
                    page++
                    if (page > 20) break // safety cap: 2000 repos
                }
            }
        }
        ApiResult.Success(all.map { it.toRepoItem() })
    }

    suspend fun listWorkflows(
        token: String,
        owner: String,
        repo: String
    ): ApiResult<List<WorkflowItem>> = withContext(Dispatchers.IO) {
        val all = mutableListOf<GhWorkflow>()
        var page = 1
        while (true) {
            val url = "$apiBase/repos/$owner/$repo/actions/workflows?per_page=100&page=$page"
            val req = authorized(token, url).build()
            when (val batch = executeJson<GhWorkflowList>(req)) {
                is ApiResult.Error -> return@withContext batch
                is ApiResult.Success -> {
                    all.addAll(batch.data.workflows)
                    if (batch.data.workflows.size < 100) break
                    page++
                    if (page > 10) break // safety cap: 1000 workflows per repo
                }
            }
        }
        ApiResult.Success(all.map { wf ->
            WorkflowItem(
                id = wf.id,
                repoId = 0L, // filled by repository layer from matching repo
                name = wf.name,
                path = wf.path,
                state = wf.state
            )
        })
    }

    /**
     * List recent runs of a workflow. Used to find the run created by our dispatch
     * and read its real start/end times and conclusion.
     */
    suspend fun listWorkflowRuns(
        token: String,
        owner: String,
        repo: String,
        workflowId: Long,
        perPage: Int = 10
    ): ApiResult<com.luxxcas.tickhub.data.GhRunList> = withContext(Dispatchers.IO) {
        val url = "$apiBase/repos/$owner/$repo/actions/workflows/$workflowId/runs?per_page=$perPage"
        val req = authorized(token, url).build()
        executeJson<com.luxxcas.tickhub.data.GhRunList>(req)
    }

    /** Fetch a single workflow run by id — precise tracking without picking up a newer run. */
    suspend fun getWorkflowRun(
        token: String,
        owner: String,
        repo: String,
        runId: Long
    ): ApiResult<com.luxxcas.tickhub.data.GhWorkflowRun> = withContext(Dispatchers.IO) {
        val url = "$apiBase/repos/$owner/$repo/actions/runs/$runId"
        val req = authorized(token, url).build()
        executeJson<com.luxxcas.tickhub.data.GhWorkflowRun>(req)
    }

    /** Trigger a workflow via workflow_dispatch. Uses numeric workflow id to avoid URL-encoding
     * issues with non-ASCII file names (e.g. 签到.yml). */
    suspend fun dispatchWorkflow(
        token: String,
        owner: String,
        repo: String,
        workflowId: Long,
        ref: String = "main"
    ): ApiResult<Int> = withContext(Dispatchers.IO) {
        val url = "$apiBase/repos/$owner/$repo/actions/workflows/$workflowId/dispatches"
        val body = buildJsonObject { put("ref", ref) }.toString()
            .toRequestBody("application/json".toMediaType())
        val req = authorized(token, url).post(body).build()
        try {
            client.newCall(req).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    // GitHub returns 204 (older) or 200 with run info (newer)
                    ApiResult.Success(response.code)
                } else {
                    ApiResult.Error(
                        parseMessage(raw) ?: "HTTP ${response.code}",
                        response.code,
                        isRateLimited(response, raw)
                    )
                }
            }
        } catch (e: IOException) {
            ApiResult.Error("网络错误：${e.message}", errorKey = "网络错误：{0}", errorArgs = listOf(e.message.orEmpty()))
        }
    }

    /** Fetch a year's Chinese holiday data from holiday-cn (State Council notices). */
    suspend fun fetchHolidayYear(year: Int): ApiResult<com.luxxcas.tickhub.data.HolidayYearData> =
        withContext(Dispatchers.IO) {
            val url = "https://raw.githubusercontent.com/NateScarlet/holiday-cn/master/$year.json"
            val req = Request.Builder().url(url).header("User-Agent", "TickHub-Android").build()
            executeJson<com.luxxcas.tickhub.data.HolidayYearData>(req)
        }

    // ---- Helpers ----

    private fun authorized(token: String, url: String): Request.Builder =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "TickHub-Android")

    private fun postForm(url: String, jsonBody: String): String? {
        val body = jsonBody.toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url(url)
            .post(body)
            .header("Accept", "application/json")
            .header("User-Agent", "TickHub-Android")
            .build()
        return try {
            client.newCall(req).execute().use { response ->
                response.body?.string()
            }
        } catch (e: IOException) {
            null
        }
    }

    private inline fun <reified T> executeJson(req: Request): ApiResult<T> {
        return try {
            client.newCall(req).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    ApiResult.Error(
                        parseMessage(raw) ?: "HTTP ${response.code}",
                        response.code,
                        isRateLimited(response, raw)
                    )
                } else {
                    parse<T>(raw)
                }
            }
        } catch (e: IOException) {
            ApiResult.Error("网络错误：${e.message}", errorKey = "网络错误：{0}", errorArgs = listOf(e.message.orEmpty()))
        }
    }

    private inline fun <reified T> parse(raw: String): ApiResult<T> {
        return try {
            ApiResult.Success(json.decodeFromString<T>(raw))
        } catch (e: SerializationException) {
            ApiResult.Error("解析响应失败：${e.message}", errorKey = "解析响应失败：{0}", errorArgs = listOf(e.message.orEmpty()))
        } catch (e: IllegalArgumentException) {
            ApiResult.Error("解析响应失败：${e.message}", errorKey = "解析响应失败：{0}", errorArgs = listOf(e.message.orEmpty()))
        }
    }

    /** 从 Response 提取限流信号，判定逻辑交给纯函数 isRateLimitedError。 */
    private fun isRateLimited(response: Response, raw: String): Boolean = isRateLimitedError(
        code = response.code,
        rateRemaining = response.header("X-RateLimit-Remaining"),
        retryAfter = response.header("Retry-After"),
        message = parseMessage(raw)
    )

    private fun parseMessage(raw: String): String? = try {
        json.decodeFromString<ErrorBody>(raw).message
    } catch (e: Exception) {
        null
    }

    private fun GhRepo.toRepoItem() = RepoItem(
        id = id,
        owner = owner.login,
        name = name,
        fullName = fullName,
        private = private,
        defaultBranch = defaultBranch,
        updatedAt = updatedAt
    )
}

sealed class TokenPoll {
    data class Success(val token: String) : TokenPoll()
    data object Pending : TokenPoll()
    data object SlowDown : TokenPoll()
    data object Expired : TokenPoll()
    data object Denied : TokenPoll()
    /** Transient network failure while in background - caller should retry, not abort. */
    data object NetworkError : TokenPoll()
}

