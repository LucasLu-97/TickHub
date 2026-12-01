package com.luxxcas.tickhub.repository

import com.luxxcas.tickhub.data.RepoItem
import com.luxxcas.tickhub.data.Rule
import com.luxxcas.tickhub.data.TriggerLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

/** JVM 测试：覆盖从 AppRepository 抽出的纯逻辑边界条件。 */
class RepositoryPureTest {

    private fun log(id: String, firedAt: Long, tracking: Boolean = false) = TriggerLog(
        id = id, ruleId = "rule", firedAt = firedAt, tracking = tracking
    )

    @Test
    fun `applyOrder 按保存顺序排列且新项追加到末尾`() {
        val a = "a"; val b = "b"; val c = "c"
        val ordered = RepositoryPure.applyOrder(listOf(c, b, a), listOf("b", "a", "missing")) { it }
        assertEquals(listOf(b, a, c), ordered)
    }

    @Test
    fun `applyOrder 空顺序原样返回同一个列表`() {
        val list = listOf("a", "b")
        assertSame(list, RepositoryPure.applyOrder(list, emptyList()) { it })
    }

    @Test
    fun `trimLogs 超过 200 条时保留最新 200 和最多 10 条在途项`() {
        val now = 1_000_000L
        val normal = (0 until 205).map { log("n$it", firedAt = now - it * 1000L) }
        // 5 条旧列表之外的在途项（firedAt 比第 200 条更旧）仍应被保留。
        val tracking = (0 until 5).map { log("t$it", firedAt = now - (300 + it) * 1000L, tracking = true) }
        val out = RepositoryPure.trimLogs(normal + tracking, now)

        assertEquals(205, out.size)
        assertEquals(normal.take(200).map { it.id }, out.take(200).map { it.id })
        assertEquals(tracking.map { it.id }, out.drop(200).map { it.id })
    }

    @Test
    fun `trimLogs 关闭超过 24 小时的 tracking 避免永久转圈`() {
        val now = 10_000_000L
        val old = log("old", firedAt = now - 25 * 60 * 60_000L, tracking = true)
        val fresh = log("fresh", firedAt = now - 1000L, tracking = true)
        val out = RepositoryPure.trimLogs(listOf(old, fresh), now)

        assertFalse(out.first { it.id == "old" }.tracking)
        assertEquals(true, out.first { it.id == "fresh" }.tracking)
    }

    @Test
    fun `trimLogs 在途项超过 10 条时只保留最新的 10 条`() {
        val now = 5_000_000L
        val normal = (0 until 200).map { log("n$it", firedAt = now - it * 1000L) }
        val tracking = (0 until 15).map { log("t$it", firedAt = now + it * 1000L, tracking = true) }
        val out = RepositoryPure.trimLogs(normal + tracking, now)

        assertEquals(210, out.size)
        assertEquals(tracking.reversed().take(10).map { it.id }, out.drop(200).map { it.id })
    }

    @Test
    fun `syncRuleRepoNames 按 repoId 同步改名且忽略未知和空仓库`() {
        val repos = listOf(
            RepoItem(id = 1L, owner = "o", name = "r", fullName = "o/new-name"),
            RepoItem(id = 2L, owner = "o", name = "blank", fullName = "")
        )
        val changed = Rule(id = "c", repoId = 1L, repoFullName = "o/old-name")
        val unknown = Rule(id = "u", repoId = 99L, repoFullName = "o/keep")
        val blank = Rule(id = "b", repoId = 2L, repoFullName = "o/keep-blank")

        val out = RepositoryPure.syncRuleRepoNames(listOf(changed, unknown, blank), repos)

        assertEquals("o/new-name", out[0].repoFullName)
        assertEquals("o/keep", out[1].repoFullName)
        assertEquals("o/keep-blank", out[2].repoFullName)
    }
}
