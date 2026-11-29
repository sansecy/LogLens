package com.logcatlens.i18n

import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogStringsTest {

    @AfterTest
    fun restore() {
        Strings.pref = "auto"
    }

    @Test
    fun `中英文字典 key 集合一致且非空`() {
        val zh = DICT[Language.ZH]!!.keys
        val en = DICT[Language.EN]!!.keys
        assertTrue(zh.isNotEmpty())
        assertEquals(zh, en, "两端 key 必须一致：zh=$zh en=$en")
        // 空占位检查：模板里的 {n} 必须连续从 0 开始（避免运行期替换失败）
        val pattern = Regex("\\{(\\d+)}")
        for ((key, template) in DICT[Language.ZH]!!) {
            val indices = pattern.findAll(template).map { it.groupValues[1].toInt() }.toList()
            assertTrue(indices == indices.distinct(), "key=$key 占位符重复")
            if (indices.isNotEmpty()) {
                assertEquals((0..indices.max()).toList(), indices.sorted(), "key=$key 占位符不连续")
            }
        }
    }

    @Test
    fun `按偏好翻译 zh 与 en`() {
        Strings.pref = "zh"
        assertEquals("设备", Strings.t("device.label"))
        assertEquals("无结果", Strings.t("find.noResults"))
        Strings.pref = "en"
        assertEquals("Device", Strings.t("device.label"))
        assertEquals("No results", Strings.t("find.noResults"))
    }

    @Test
    fun `占位符替换`() {
        Strings.pref = "zh"
        assertEquals("显示 3 / 共 10 条", Strings.t("count.display", 3, 10))
        assertEquals("已连接 Pixel (emulator-5554)", Strings.t("msg.connected", "Pixel (emulator-5554)"))
        Strings.pref = "en"
        assertEquals("Showing 3 / 10 entries", Strings.t("count.display", 3, 10))
        assertEquals("Connected to Pixel", Strings.t("msg.connected", "Pixel"))
    }

    @Test
    fun `Msg 翻译并替换参数`() {
        Strings.pref = "zh"
        assertEquals("adb 不可用：boom", Strings.t(msg("msg.adbUnavailable", "boom")))
        Strings.pref = "en"
        assertEquals("adb unavailable: boom", Strings.t(msg("msg.adbUnavailable", "boom")))
    }

    @Test
    fun `缺 key 回退返回 key 本身`() {
        Strings.pref = "zh"
        assertEquals("no.such.key", Strings.t("no.such.key"))
        assertEquals("no.such.key", Strings.t(msg("no.such.key", "x")))
    }

    @Test
    fun `resolved 按偏好解析`() {
        Strings.pref = "zh"
        assertEquals(Language.ZH, Strings.resolved)
        Strings.pref = "en"
        assertEquals(Language.EN, Strings.resolved)
        // auto：与系统语言判定一致
        Strings.pref = "auto"
        val expected = if (Locale.getDefault().language == "zh") Language.ZH else Language.EN
        assertEquals(expected, Strings.resolved)
    }
}
