package com.deepseek.screentranslator.core.translate

import com.deepseek.screentranslator.core.model.AppConfig
import com.deepseek.screentranslator.core.model.GlossaryEntry
import com.deepseek.screentranslator.core.model.IntRect
import com.deepseek.screentranslator.core.model.OcrBlock
import com.deepseek.screentranslator.core.model.TargetLanguage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepSeekProtocolTest {

    @Test
    fun `buildBatchRequestJson sets deepseek-flash thinking disabled and json_object format`() {
        val blocks = listOf(
            OcrBlock(0, "Start Game", IntRect(0, 0, 100, 30)),
            OcrBlock(1, "Press any key", IntRect(0, 40, 120, 70))
        )
        val config = AppConfig(
            targetLanguage = TargetLanguage.SIMPLIFIED_CHINESE,
            glossary = listOf(GlossaryEntry("Elden Ring", "艾尔登法环"))
        )

        val requestStr = DeepSeekProtocol.buildBatchRequestJson(blocks, config)
        val root = Json.parseToJsonElement(requestStr).jsonObject

        assertEquals("deepseek-flash", root["model"]?.jsonPrimitive?.content)
        assertEquals("disabled", root["thinking"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertEquals("json_object", root["response_format"]?.jsonObject?.get("type")?.jsonPrimitive?.content)
        assertTrue(requestStr.contains("艾尔登法环"))
    }

    @Test
    fun `parseCompletionResponse parses standard DeepSeek batch JSON response`() {
        val rawBody = """
            {
              "choices": [
                {
                  "message": {
                    "role": "assistant",
                    "content": "{\"items\":[{\"id\":0,\"t\":\"开始游戏\"},{\"id\":1,\"t\":\"按任意键继续\"}]}"
                  }
                }
              ]
            }
        """.trimIndent()

        val map = DeepSeekProtocol.parseCompletionResponse(rawBody)
        assertEquals(2, map.size)
        assertEquals("开始游戏", map[0])
        assertEquals("按任意键继续", map[1])
    }

    @Test
    fun `parseBatchContentJson tolerates markdown code fences`() {
        val fenced = """
            ```json
            {"items":[{"id":0,"t":"设置"}]}
            ```
        """.trimIndent()

        val map = DeepSeekProtocol.parseBatchContentJson(fenced)
        assertEquals("设置", map[0])
    }

    @Test
    fun `parseSseDelta extracts streaming token content`() {
        val line = """{"choices":[{"delta":{"content":"你好"}}]}"""
        assertEquals("你好", DeepSeekProtocol.parseSseDelta(line))
        assertEquals(null, DeepSeekProtocol.parseSseDelta("[DONE]"))
    }
}
