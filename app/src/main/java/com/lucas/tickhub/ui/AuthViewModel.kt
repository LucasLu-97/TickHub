package com.lucas.tickhub.ui
import com.lucas.tickhub.di.AppGraph

import android.app.Application
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lucas.tickhub.network.ApiResult
import com.lucas.tickhub.network.TokenPoll
import com.lucas.tickhub.network.tokenPollTerminal
import com.lucas.tickhub.util.AppLogger
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** GitHub OAuth device-flow login and logout. All state lives in AppGraph. */
class AuthViewModel(app: Application) : AndroidViewModel(app) {

    private val c = AppGraph.get(app)
    private var pollJob: Job? = null

    val login: StateFlow<LoginUiState> get() = c.login
    val themeMode: StateFlow<Int> get() = c.themeMode

    fun clientConfigured(): Boolean = c.api.isClientConfigured()

    fun setLanguage(lang: com.lucas.tickhub.util.L10n.Lang) = c.setLanguage(lang)

    fun startDeviceFlow() {
        // Cancel any in-flight poll so "retry / new code" cannot leave two
        // loops writing the same login state (old code may win after new login).
        pollJob?.cancel()
        c.authState.setLogin(LoginUiState(status = "正在请求设备码…", loading = true))
        pollJob = viewModelScope.launch {
            when (val result = c.api.requestDeviceCode()) {
                is ApiResult.Error -> {
                    AppLogger.e("Auth", "device code request failed: ${result.message}")
                    c.authState.setLogin(LoginUiState(
                        errorKey = result.errorKey,
                        errorArgs = result.errorArgs,
                        error = if (result.errorKey == null) result.message else null
                    ))
                }
                is ApiResult.Success -> {
                    val device = result.data
                    AppLogger.i("Auth", "device code obtained, expiresIn=${device.expiresIn}s interval=${device.interval}s")
                    c.authState.setLogin(LoginUiState(
                        userCode = device.userCode,
                        verificationUri = device.verificationUri,
                        status = "请在浏览器输入设备码完成授权，完成后本 APP 会自动进入，无需其他操作",
                        loading = false
                    ))
                    pollLoop(device.deviceCode, device.interval.coerceAtLeast(5), device.expiresIn)
                }
            }
        }
    }

    private suspend fun pollLoop(deviceCode: String, intervalSec: Int, expiresIn: Int) {
        val deadline = System.currentTimeMillis() + expiresIn * 1000L
        var currentInterval = intervalSec
        var consecutiveNetworkErrors = 0
        while (System.currentTimeMillis() < deadline) {
            kotlin.coroutines.coroutineContext.ensureActive() // cancelled by a newer startDeviceFlow()
            delay(currentInterval * 1000L)
            when (val result = c.api.pollToken(deviceCode)) {
                is ApiResult.Error -> {
                    // 网络/解析类错误可重试，继续累计；终态业务错误（设备码过期、
                    // 拒绝授权、客户端配置错误等）不再轮询，立即给出可翻译原因。
                    if (tokenPollTerminal(result.errorKey)) {
                        AppLogger.w("Auth", "poll terminal error: ${result.errorKey}")
                        terminalError(when (result.errorKey?.lowercase()) {
                            "expired_token", "expired" -> "设备码已过期，请重新发起"
                            "access_denied" -> "你拒绝了授权"
                            else -> "GitHub Client ID 未配置，请先在 OAuth App 注册后重新构建"
                        })
                        return
                    }
                    consecutiveNetworkErrors++
                    AppLogger.w("Auth", "poll error (transient #$consecutiveNetworkErrors): ${result.message}")
                    c.authState.updateLogin { it.copy(
                        status = "正在等待授权完成，登录会自动继续，请稍候…",
                        error = null
                    ) }
                }
                is ApiResult.Success -> {
                    when (val poll = result.data) {
                        is TokenPoll.Success -> {
                            AppLogger.i("Auth", "token obtained, fetching user")
                            val persisted = c.tokenStore.saveToken(poll.token)
                            val userResult = c.api.getCurrentUser(poll.token)
                            // M7: don't overwrite the stored username with a placeholder
                            // when /user fails (transient network/rate-limit).
                            val loginName = if (userResult is ApiResult.Success) {
                                val name = userResult.data.login
                                // 401 隐式登出只清了 token，仓库/规则/日志仍留在磁盘上。
                                // 换账号登录时必须先清掉旧账号数据，否则会继承旧账号的
                                // 仓库与规则；同账号重连（用户名相同）则不清，保留数据。
                                val oldUser = c.repository.loggedInUserOnce()
                                if (!oldUser.isNullOrBlank() && oldUser != name) {
                                    AppLogger.i("Auth", "account switched, clearing old user data")
                                    c.repository.clearAllUserData()
                                }
                                c.repository.saveUser(name, userResult.data.avatarUrl)
                                name
                            } else {
                                val placeholder = com.lucas.tickhub.util.L10n.tNow("GitHub 用户")
                                // Seed a display name only if none was ever stored;
                                // never overwrite a real name with the placeholder.
                                c.repository.saveUserIfMissing(placeholder)
                                placeholder
                            }
                            AppLogger.i("Auth", "LOGIN OK persisted=$persisted")
                            // If Keystore is unavailable the token is process-only —
                            // make that visible so the user isn't confused by
                            // "logged in" + silent background failures after restart.
                            c.authState.setLogin(LoginUiState(
                                isLoggedIn = true,
                                status = "登录成功：" + loginName,
                                statusKey = if (persisted) "登录成功：{0}" else null,
                                statusArgs = listOf(loginName)
                            ))
                            if (!persisted) {
                                // statusKey 会被 UI 立即消费清除，降级提示改用一次性 Toast，
                                // 避免用户以为 token 已持久保存。
                                Toast.makeText(
                                    getApplication(),
                                    com.lucas.tickhub.util.L10n.tNow("安全存储不可用，重启后需重新登录"),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            return
                        }
                        TokenPoll.Pending -> {
                            if (consecutiveNetworkErrors > 0) {
                                consecutiveNetworkErrors = 0
                                c.authState.updateLogin { it.copy(status = "正在确认授权结果，请稍候…") }
                            }
                        }
                        TokenPoll.SlowDown -> currentInterval = (currentInterval + 5).coerceAtMost(60)
                        TokenPoll.NetworkError -> {
                            consecutiveNetworkErrors++
                            AppLogger.d("Auth", "poll network unreachable (#$consecutiveNetworkErrors), retrying")
                            c.authState.updateLogin { it.copy(
                                status = "正在等待授权完成，登录会自动继续，请稍候…",
                                error = null
                            ) }
                        }
                        TokenPoll.Expired -> {
                            terminalError("设备码已过期，请重新发起")
                            return
                        }
                        TokenPoll.Denied -> {
                            terminalError("你拒绝了授权")
                            return
                        }
                    }
                }
            }
        }
        terminalError("授权超时，请重试")
    }

    /** 轮询终态：错误提示独占屏幕，设备码卡片不再与错误同时显示。 */
    private fun terminalError(message: String) {
        c.authState.updateLogin {
            it.copy(
                userCode = null,
                verificationUri = null,
                status = "",
                error = message,
                loading = false,
                errorKey = null,
                errorArgs = emptyList()
            )
        }
    }

    /** UI 展示过一次性状态提示后调用，避免语言切换后重复显示旧 statusKey。 */
    fun consumeStatusKey() {
        c.authState.updateLogin { it.copy(statusKey = null, statusArgs = emptyList()) }
    }

    /** 用户主动取消设备码登录：停掉轮询并复位登录态，避免旧轮询继续写状态。 */
    fun cancelDeviceFlow() {
        pollJob?.cancel()
        pollJob = null
        c.authState.setLogin(LoginUiState())
    }

    fun logout() = c.logout()
}
