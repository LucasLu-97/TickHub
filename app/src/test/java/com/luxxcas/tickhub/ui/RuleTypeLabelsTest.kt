package com.luxxcas.tickhub.ui

import com.luxxcas.tickhub.data.RuleType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 共享标签表的完整性：覆盖全部 RuleType（含 deprecated 项），且中文标签非空。 */
class RuleTypeLabelsTest {

    @Test
    fun labelsCoverEveryRuleTypeIncludingDeprecated() {
        val missing = RuleType.entries.filterNot { it in RULE_TYPE_LABELS }
        assertTrue("缺少标签的 RuleType: $missing", missing.isEmpty())
        assertEquals(RuleType.entries.size, RULE_TYPE_LABELS.size)
    }

    @Test
    fun chineseLabelsAreNotBlank() {
        RuleType.entries.forEach { type ->
            val label = RULE_TYPE_LABELS[type]
            assertTrue("$type 缺少标签", label != null)
            assertTrue("$type 的中文标签为空", label!!.isNotBlank())
        }
    }
}
