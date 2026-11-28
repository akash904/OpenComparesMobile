package com.opencompares.android.agent

import com.opencompares.android.chatgpt.ResponseTurn
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentLoopTest {

    private val priceTool = AgentTool(
        name = "get_price",
        description = "Price of an item",
        parameters = JSONObject("""{"type":"object","properties":{"item":{"type":"string"}},"required":["item"]}""")
    ) { args -> JSONObject().put("item", args.optString("item")).put("price", 129).toString() }

    private fun call(id: String, name: String, args: String) =
        JSONObject().put("type", "function_call").put("id", "fc_$id").put("call_id", "call_$id").put("name", name).put("arguments", args)

    private fun reasoning() = JSONObject().put("type", "reasoning").put("id", "rs_1").put("encrypted_content", "opaque")

    @Test
    fun runsToolsAndSendsTheResultsBackUntilTheModelAnswers() = runBlocking {
        val seen = mutableListOf<JSONArray>()
        val loop = AgentLoop(listOf(priceTool), turn = { input, tools ->
            seen += JSONArray(input.toString())
            assertEquals("get_price", tools.getJSONObject(0).getString("name"))
            if (seen.size == 1) ResponseTurn("", listOf(reasoning(), call("1", "get_price", """{"item":"basmati"}""")))
            else ResponseTurn("Basmati is ₹129.", emptyList())
        })
        val input = JSONArray().put(JSONObject().put("role", "user").put("content", "price of basmati?"))
        val result = loop.run(input)

        assertTrue(result.finished)
        assertEquals("Basmati is ₹129.", result.text)
        assertEquals(listOf("get_price"), result.steps.map { it.tool })
        assertEquals("basmati", result.steps[0].args.getString("item"))
        // The second turn got the user message, the reasoning and the call as they came (without
        // server ids), then the tool's output under the same call id.
        val second = seen[1]
        assertEquals(4, second.length())
        assertEquals("reasoning", second.getJSONObject(1).getString("type"))
        assertFalse(second.getJSONObject(1).has("id"))
        assertEquals("opaque", second.getJSONObject(1).getString("encrypted_content"))
        assertFalse(second.getJSONObject(2).has("id"))
        val output = second.getJSONObject(3)
        assertEquals("function_call_output", output.getString("type"))
        assertEquals("call_1", output.getString("call_id"))
        assertEquals(129, JSONObject(output.getString("output")).getInt("price"))
    }

    @Test
    fun anUnknownToolOrAFailingOneIsReportedToTheModel() = runBlocking {
        val failing = AgentTool("read_page", "Reads a page", JSONObject("""{"type":"object","properties":{}}""")) { error("The page didn't load") }
        var turns = 0
        val outputs = mutableListOf<String>()
        val loop = AgentLoop(listOf(failing), turn = { input, _ ->
            turns++
            if (turns == 1) ResponseTurn("", listOf(call("1", "read_page", "{}"), call("2", "fly", "{}")))
            else {
                for (i in 0 until input.length()) input.getJSONObject(i).optString("output").takeIf { it.isNotEmpty() }?.let { outputs += it }
                ResponseTurn("Sorry.", emptyList())
            }
        })
        loop.run(JSONArray())
        assertTrue(outputs[0].contains("The page didn't load"))
        assertTrue(outputs[1].contains("no tool called fly"))
    }

    @Test
    fun photosFollowTheToolResultsAndAQuestionEndsTheRun() = runBlocking {
        var pending = emptyList<JSONObject>()
        var asked = false
        val look = AgentTool("look_at", "Shows photos", JSONObject("""{"type":"object","properties":{}}""")) {
            pending = listOf(JSONObject().put("role", "user").put("content", "photo here"))
            "The photos follow."
        }
        val ask = AgentTool("ask_shopper", "Asks", JSONObject("""{"type":"object","properties":{}}""")) {
            asked = true
            "Asked."
        }
        val seen = mutableListOf<JSONArray>()
        val loop = AgentLoop(
            listOf(look, ask),
            turn = { input, _ ->
                seen += JSONArray(input.toString())
                if (seen.size == 1) ResponseTurn("", listOf(call("1", "look_at", "{}")))
                else ResponseTurn("", listOf(call("2", "ask_shopper", "{}")))
            },
            afterTools = { pending.also { pending = emptyList() } },
            stopNow = { asked }
        )
        val result = loop.run(JSONArray())
        // The photo message comes right after the look_at output, and only once.
        val second = seen[1]
        assertEquals("function_call_output", second.getJSONObject(1).getString("type"))
        assertEquals("photo here", second.getJSONObject(2).getString("content"))
        // The question ended the run without another model turn.
        assertEquals(2, seen.size)
        assertTrue(result.finished)
        assertEquals("", result.text)
    }

    @Test
    fun stopsAfterTheTurnLimit() = runBlocking {
        val loop = AgentLoop(listOf(priceTool), maxTurns = 3, turn = { _, _ ->
            ResponseTurn("", listOf(call("x", "get_price", """{"item":"rice"}""")))
        })
        val result = loop.run(JSONArray())
        assertFalse(result.finished)
        assertEquals(3, result.steps.size)
    }
}
