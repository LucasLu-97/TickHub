package com.lucas.tickhub.network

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
}
