package com.example.tools

import com.squareup.moshi.Moshi
import com.squareup.moshi.Types

data class RemoteNotebookLmItem(
    val id: String,
    val title: String,
    val sourceCount: Int = 0,
    val updatedAt: String = "",
)

data class RemoteNotebookLmSource(
    val id: String,
    val title: String,
    val type: String = "",
)

data class RemoteNotebookLmDetails(
    val id: String,
    val title: String,
    val summary: String = "",
    val suggestedTopics: List<String> = emptyList(),
    val sources: List<RemoteNotebookLmSource> = emptyList(),
)

data class RemoteNotebookLmAnswer(
    val answer: String,
    val conversationId: String? = null,
)

/**
 * Typed client for Darren's live NotebookLM MCP server (`http://127.0.0.1:8766/mcp` or any
 * configured MCP endpoint exposing `notebook_list`, `notebook_get`, `notebook_describe`,
 * `notebook_query`, and `note`). Reuses [McpHttpClient] strictly with zero extra dependencies.
 */
class NotebookLmMcpClient(
    private val mcpClient: McpHttpClient = McpHttpClient(),
) {

    suspend fun listNotebooks(
        serverUrl: String,
        bearerToken: String = "",
        maxResults: Int = 50,
    ): Result<List<RemoteNotebookLmItem>> {
        return mcpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = "notebook_list",
            arguments = mapOf("max_results" to maxResults),
        ).map { raw -> parseNotebookList(raw) }
    }

    suspend fun getNotebookDetails(
        serverUrl: String,
        bearerToken: String = "",
        notebookId: String,
        fallbackTitle: String = "",
    ): Result<RemoteNotebookLmDetails> {
        val getRes = mcpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = "notebook_get",
            arguments = mapOf("notebook_id" to notebookId),
        )
        if (getRes.isFailure) {
            return Result.failure(getRes.exceptionOrNull() ?: IllegalStateException("Could not load notebook."))
        }
        val base = parseNotebookGet(getRes.getOrThrow(), notebookId, fallbackTitle)

        // Best-effort describe for overview + suggested research topics
        val descRes = mcpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = "notebook_describe",
            arguments = mapOf("notebook_id" to notebookId),
        )
        val (summary, topics) = descRes.getOrNull()?.let { parseNotebookDescribe(it) } ?: ("" to emptyList())
        return Result.success(
            base.copy(
                summary = summary.ifBlank { base.summary },
                suggestedTopics = topics.ifEmpty { base.suggestedTopics },
            )
        )
    }

    suspend fun queryNotebook(
        serverUrl: String,
        bearerToken: String = "",
        notebookId: String,
        query: String,
        conversationId: String? = null,
    ): Result<RemoteNotebookLmAnswer> {
        val args = buildMap<String, Any?> {
            put("notebook_id", notebookId)
            put("query", query.trim())
            if (!conversationId.isNullOrBlank()) {
                put("conversation_id", conversationId)
            }
        }
        return mcpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = "notebook_query",
            arguments = args,
        ).map { raw -> parseNotebookQuery(raw) }
    }

    suspend fun createNote(
        serverUrl: String,
        bearerToken: String = "",
        notebookId: String,
        title: String,
        content: String,
    ): Result<String> {
        return mcpClient.callTool(
            serverUrl = serverUrl,
            bearerToken = bearerToken,
            toolName = "note",
            arguments = mapOf(
                "notebook_id" to notebookId,
                "action" to "create",
                "title" to title.trim().ifEmpty { "Mama Research Note" },
                "content" to content.trim(),
            ),
        )
    }

    companion object {
        const val DEFAULT_LOCAL_NOTEBOOKLM_URL = "http://127.0.0.1:8766/mcp"

        private val moshi = Moshi.Builder().build()
        private val mapAdapter = moshi.adapter<Map<String, Any?>>(
            Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
        )
        private val listAdapter = moshi.adapter<List<Any?>>(
            Types.newParameterizedType(List::class.java, Any::class.java)
        )

        internal fun parseNotebookList(raw: String): List<RemoteNotebookLmItem> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val rawItems: List<*> = runCatching {
                if (trimmed.startsWith("[")) {
                    listAdapter.fromJson(trimmed)
                } else {
                    val obj = mapAdapter.fromJson(trimmed)
                    (obj?.get("notebooks") as? List<*>)
                        ?: (obj?.get("items") as? List<*>)
                        ?: (obj?.get("data") as? List<*>)
                }
            }.getOrNull() ?: return emptyList()

            return rawItems.mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val id = (map["id"] ?: map["notebook_id"])?.toString()?.trim().orEmpty()
                if (id.isEmpty()) return@mapNotNull null
                val title = (map["title"] ?: map["name"])?.toString()?.trim().orEmpty()
                    .ifEmpty { "Untitled Notebook" }
                val sourceCount = (map["source_count"] as? Number)?.toInt()
                    ?: (map["sources_count"] as? Number)?.toInt()
                    ?: (map["sources"] as? List<*>)?.size
                    ?: 0
                val updatedAt = (map["updated_at"] ?: map["modified_at"] ?: map["created_at"])
                    ?.toString()?.trim().orEmpty()
                RemoteNotebookLmItem(
                    id = id,
                    title = title,
                    sourceCount = sourceCount,
                    updatedAt = updatedAt,
                )
            }
        }

        internal fun parseNotebookGet(
            raw: String,
            fallbackId: String,
            fallbackTitle: String,
        ): RemoteNotebookLmDetails {
            val obj = runCatching { mapAdapter.fromJson(raw.trim()) }.getOrNull()
            val container = (obj?.get("notebook") as? Map<*, *>) ?: obj
            val id = (container?.get("id") ?: container?.get("notebook_id"))?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() } ?: fallbackId
            val title = (container?.get("title") ?: container?.get("name"))?.toString()?.trim()
                ?.takeIf { it.isNotEmpty() } ?: fallbackTitle.ifEmpty { "NotebookLM Notebook" }
            val rawSources = (container?.get("sources") as? List<*>)
                ?: (obj?.get("sources") as? List<*>)
                ?: emptyList<Any?>()
            val sources = rawSources.mapNotNull { entry ->
                val map = entry as? Map<*, *> ?: return@mapNotNull null
                val sId = (map["id"] ?: map["source_id"])?.toString()?.trim().orEmpty()
                val sTitle = (map["title"] ?: map["name"] ?: map["url"])?.toString()?.trim().orEmpty()
                if (sTitle.isEmpty() && sId.isEmpty()) return@mapNotNull null
                val sType = (map["type"] ?: map["source_type"])?.toString()?.trim().orEmpty()
                RemoteNotebookLmSource(
                    id = sId.ifEmpty { sTitle },
                    title = sTitle.ifEmpty { sId },
                    type = sType,
                )
            }
            return RemoteNotebookLmDetails(
                id = id,
                title = title,
                sources = sources,
            )
        }

        internal fun parseNotebookDescribe(raw: String): Pair<String, List<String>> {
            val obj = runCatching { mapAdapter.fromJson(raw.trim()) }.getOrNull()
                ?: return raw.trim() to emptyList()
            val summary = (obj["summary"] ?: obj["description"] ?: obj["overview"])
                ?.toString()?.trim().orEmpty()
            val rawTopics = (obj["suggested_topics"] as? List<*>)
                ?: (obj["topics"] as? List<*>)
                ?: (obj["questions"] as? List<*>)
                ?: emptyList<Any?>()
            val topics = rawTopics.mapNotNull { item ->
                when (item) {
                    is String -> item.trim().takeIf { it.isNotEmpty() }
                    is Map<*, *> -> (item["question"] ?: item["prompt"] ?: item["topic"] ?: item["title"])
                        ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    else -> null
                }
            }.take(6)
            return summary to topics
        }

        internal fun parseNotebookQuery(raw: String): RemoteNotebookLmAnswer {
            val trimmed = raw.trim()
            val obj = runCatching { mapAdapter.fromJson(trimmed) }.getOrNull()
            if (obj == null) {
                return RemoteNotebookLmAnswer(answer = trimmed)
            }
            val answer = (obj["answer"] ?: obj["response"] ?: obj["text"] ?: obj["result"])
                ?.toString()?.trim().orEmpty()
                .ifEmpty { trimmed }
            val convId = (obj["conversation_id"] ?: obj["conversationId"])
                ?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            return RemoteNotebookLmAnswer(answer = answer, conversationId = convId)
        }
    }
}
