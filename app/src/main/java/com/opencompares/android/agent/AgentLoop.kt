package com.opencompares.android.agent

import com.opencompares.android.chatgpt.ResponseTurn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.json.JSONArray
import org.json.JSONObject

/**
 * Something the agent can do, offered to the model as a function: its [name], what it is for,
 * the JSON Schema of its arguments, and what running it returns (text, usually JSON).
 */
class AgentTool(
    val name: String,
    val description: String,
    val parameters: JSONObject,
    val run: suspend (args: JSONObject) -> String
) {
    fun definition(): JSONObject = JSONObject()
        .put("type", "function")
        .put("name", name)
        .put("description", description)
        .put("parameters", parameters)
}

/** One tool call the agent made, and what it got back, for showing progress and for tests. */
data class AgentStep(val tool: String, val args: JSONObject, val output: String)

/** How a run ended: the model's final words, and every tool call on the way. */
data class AgentResult(val text: String, val steps: List<AgentStep>, val finished: Boolean)

/**
 * The agent's loop: send the conversation and the tools, run whatever tools the model calls,
 * send the results back, and repeat until it answers without calling a tool.
 *
 * Nothing is stored at OpenAI between calls (plan usage needs `store: false`), so [input] holds
 * the whole conversation: each turn's output items (reasoning, messages, tool calls) are added
 * to it as they came, then a `function_call_output` for each call.
 */
class AgentLoop(
    private val tools: List<AgentTool>,
    /** One model turn: the conversation so far and the tool definitions, to what the model did. */
    private val turn: suspend (input: JSONArray, tools: JSONArray) -> ResponseTurn,
    private val maxTurns: Int = MAX_TURNS,
    /**
     * Messages to add after a round of tool results, such as the photos a tool cropped: a
     * tool's output can only be text, so photos follow as a message of their own.
     */
    private val afterTools: () -> List<JSONObject> = { emptyList() },
    /** True when a tool's result ends the run, such as a question put to the shopper. */
    private val stopNow: () -> Boolean = { false }
) {
    private val byName = tools.associateBy { it.name }
    private val definitions = JSONArray().apply { tools.forEach { put(it.definition()) } }

    /**
     * Runs until the model answers, or [maxTurns] turns. [onStep] hears each tool call as it
     * starts (output empty) and again when it is done.
     */
    suspend fun run(input: JSONArray, onStep: (AgentStep) -> Unit = {}): AgentResult {
        val steps = mutableListOf<AgentStep>()
        repeat(maxTurns) {
            val result = turn(input, definitions)
            result.items.forEach { input.put(replayable(it)) }
            val calls = result.toolCalls
            if (calls.isEmpty()) return AgentResult(result.text, steps, finished = true)
            // A turn's calls run at the same time (searches on different sites don't wait for
            // each other); their results go back in the order they were called.
            val done = coroutineScope {
                calls.map { call ->
                    async {
                        val name = call.optString("name")
                        val args = runCatching { JSONObject(call.optString("arguments").ifEmpty { "{}" }) }.getOrElse { JSONObject() }
                        onStep(AgentStep(name, args, ""))
                        val output = byName[name]?.let { tool ->
                            runCatching { tool.run(args) }.getOrElse { e ->
                                if (e is CancellationException) throw e
                                JSONObject().put("error", e.message ?: e.toString()).toString()
                            }
                        } ?: JSONObject().put("error", "There is no tool called $name.").toString()
                        AgentStep(name, args, output).also(onStep) to call.optString("call_id")
                    }
                }.awaitAll()
            }
            for ((step, callId) in done) {
                steps += step
                input.put(
                    JSONObject()
                        .put("type", "function_call_output")
                        .put("call_id", callId)
                        .put("output", step.output)
                )
            }
            afterTools().forEach { input.put(it) }
            if (stopNow()) return AgentResult("", steps, finished = true)
        }
        return AgentResult("", steps, finished = false)
    }

    companion object {
        /** Model turns at most in one run: plenty for searching, reading and comparing. */
        const val MAX_TURNS = 16

        /**
         * An output item as it can be sent back: without the server's id, since nothing was
         * stored under it (with `store: false` an id that points nowhere is refused).
         */
        fun replayable(item: JSONObject): JSONObject {
            val copy = JSONObject(item.toString())
            copy.remove("id")
            return copy
        }
    }
}
