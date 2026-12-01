package com.luxxcas.tickhub.util

import org.junit.Assert.assertEquals
import org.junit.Test

/** substitute() 的边界行为：通过 formatZh / tFormatEn 这两个纯函数入口覆盖。 */
class L10nTest {

    @Test
    fun substituteDoesNotReplacePlaceholderInsideArgument() {
        // 单次扫描：参数里自带的 "{1}" 不能被后续轮次再次替换
        assertEquals(
            "已删除 {1} 条关联规则",
            L10n.formatZh("已删除 {0} 条关联规则", listOf("{1}"))
        )
        assertEquals(
            "a / {0} / c",
            L10n.formatZh("{0} / {1} / {2}", listOf("a", "{0}", "c"))
        )
    }

    @Test
    fun substituteLeavesOutOfRangeIndexUntouched() {
        // 越界索引与非数字索引都保留原样，不抛异常
        assertEquals("扫描 {2}", L10n.formatZh("扫描 {2}", listOf("a", "b")))
        assertEquals("扫描 {0}", L10n.formatZh("扫描 {0}", emptyList()))
        assertEquals("耗时 {x}", L10n.formatZh("耗时 {x}", listOf("5")))
        assertEquals("耗时 {-1}", L10n.formatZh("耗时 {-1}", listOf("5")))
    }

    @Test
    fun substituteLeavesUnclosedBraceUntouched() {
        assertEquals("耗时 {0 分钟", L10n.formatZh("耗时 {0 分钟", listOf("5")))
        assertEquals("耗时 {", L10n.formatZh("耗时 {", listOf("5")))
        assertEquals("耗时 0}", L10n.formatZh("耗时 0}", listOf("5")))
    }

    @Test
    fun substituteHandlesAdjacentAndRepeatedPlaceholders() {
        assertEquals("5/5", L10n.formatZh("{0}/{0}", listOf("5")))
        assertEquals("a5b", L10n.formatZh("{0}{1}{2}", listOf("a", "5", "b")))
        assertEquals("没有占位符", L10n.formatZh("没有占位符", listOf("x")))
    }

    @Test
    fun englishTemplateIsTranslatedThenFormatted() {
        assertEquals(
            "Removed {1} linked rule(s)",
            L10n.tFormatEn("已删除 {0} 条关联规则", listOf("{1}"))
        )
    }
}
