package com.luxxcas.tickhub.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM 单测：403 限流判定纯函数，覆盖主/二级限流与普通权限错误的区分。 */
class ApiResultTest {

    @Test
    fun `429 一律算限流`() {
        assertTrue(isRateLimitedError(429, null, null, null))
        assertTrue(isRateLimitedError(429, "42", null, "anything"))
    }

    @Test
    fun `403 且 remaining 为 0 是主限流`() {
        assertTrue(isRateLimitedError(403, "0", null, null))
        assertFalse(isRateLimitedError(403, "1", null, null))
    }

    @Test
    fun `403 带 Retry-After 是限流`() {
        assertTrue(isRateLimitedError(403, null, "60", null))
        assertTrue(isRateLimitedError(403, "1", "2026-11-29T00:00:00Z", null))
        assertFalse(isRateLimitedError(403, null, "", null)) // 空头不算信号
    }

    @Test
    fun `403 带二级限流文案也算限流且忽略大小写`() {
        assertTrue(isRateLimitedError(403, null, null, "You have exceeded a secondary rate limit"))
        assertTrue(isRateLimitedError(403, null, null, "API rate limit exceeded"))
        assertTrue(isRateLimitedError(403, null, null, "SECONDARY RATE LIMIT"))
    }

    @Test
    fun `普通 403 是权限错误不是限流`() {
        assertFalse(isRateLimitedError(403, null, null, null))
        assertFalse(isRateLimitedError(403, null, null, "Resource not accessible by integration"))
        assertFalse(isRateLimitedError(403, "1", "", "Forbidden"))
    }

    @Test
    fun `其他状态码与网络错误不算限流`() {
        assertFalse(isRateLimitedError(500, "0", "60", "rate limit exceeded"))
        assertFalse(isRateLimitedError(404, "0", "60", "secondary rate limit"))
        assertFalse(isRateLimitedError(null, null, null, null))
    }

    @Test
    fun `expired_token 与 expired 都是轮询终态错误`() {
        assertTrue(tokenPollTerminal("expired_token"))
        assertTrue(tokenPollTerminal("EXPIRED_TOKEN")) // 大小写不敏感
        assertTrue(tokenPollTerminal("expired"))
    }

    @Test
    fun `access_denied 与客户端配置错误都是轮询终态错误`() {
        assertTrue(tokenPollTerminal("access_denied"))
        assertTrue(tokenPollTerminal("invalid_client"))
        assertTrue(tokenPollTerminal("unsupported_grant_type"))
        assertTrue(tokenPollTerminal("incorrect_client_credentials"))
        assertTrue(tokenPollTerminal("device_flow_disabled"))
    }

    @Test
    fun `未知 error 与可恢复状态不是终态错误`() {
        assertFalse(tokenPollTerminal("some_future_github_error"))
        assertFalse(tokenPollTerminal("authorization_pending"))
        assertFalse(tokenPollTerminal("slow_down"))
    }

    @Test
    fun `缺 access_token 与普通网络错误都按可重试分类`() {
        // 两种场景都不携带终态错误码，pollLoop 应继续累计网络错误并重试
        assertFalse(tokenPollTerminal(null))
        assertFalse(tokenPollTerminal(""))
        assertFalse(tokenPollTerminal("响应缺少 access_token"))
    }

    @Test
    fun `终态错误码按机器码分别映射中文文案`() {
        assertEquals("设备码已过期，请重新发起", terminalPollMessage("expired_token"))
        assertEquals("设备码已过期，请重新发起", terminalPollMessage("expired"))
        assertEquals("你拒绝了授权", terminalPollMessage("access_denied"))
        assertEquals("GitHub 未启用设备码登录，请检查 OAuth App 配置", terminalPollMessage("device_flow_disabled"))
        assertEquals("GitHub Client ID 未配置或无效，请检查 OAuth App 配置", terminalPollMessage("invalid_client"))
        assertEquals("GitHub 授权配置错误，请检查 Client ID 与 Secret", terminalPollMessage("unsupported_grant_type"))
        assertEquals("GitHub 授权配置错误，请检查 Client ID 与 Secret", terminalPollMessage("incorrect_client_credentials"))
    }

    @Test
    fun `未知错误码回退到通用提示且大小写空白归一`() {
        assertEquals("授权失败，请重试", terminalPollMessage("some_future_github_error"))
        assertEquals("授权失败，请重试", terminalPollMessage(null))
        assertEquals("授权失败，请重试", terminalPollMessage(""))
        assertEquals("你拒绝了授权", terminalPollMessage("  ACCESS_DENIED  "))
    }
}
