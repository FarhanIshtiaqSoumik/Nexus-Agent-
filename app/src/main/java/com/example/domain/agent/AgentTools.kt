package com.example.domain.agent

import com.example.data.remote.providers.AgentToolDefinition
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

object AgentTools {

    fun availableToolDefinitions(
        allowSearch: Boolean,
        allowLocalFiles: Boolean,
        allowGmail: Boolean,
        allowDrive: Boolean,
        allowDocs: Boolean,
        allowSheets: Boolean,
        allowCalendar: Boolean,
    ): List<AgentToolDefinition> {
        val list = mutableListOf<AgentToolDefinition>()

        // Public web page reading is always available
        list += tool(
            name = "web_read_url",
            description = "Fetch and extract readable text from a user-supplied public http/https URL. Blocks private/local addresses.",
            props = mapOf("url" to strProp("Public HTTP or HTTPS URL to read.")),
            required = listOf("url")
        )

        if (allowSearch) {
            list += tool(
                name = "web_search",
                description = "Search the public web using the user-configured search provider (Tavily or Brave).",
                props = mapOf("query" to strProp("Search query string.")),
                required = listOf("query")
            )
        }

        if (allowLocalFiles) {
            list += tool(
                name = "local_file_read",
                description = "Read the contents of an authorized local plain-text or Markdown file by its URI.",
                props = mapOf("uri" to strProp("Content URI of the user-authorized local file.")),
                required = listOf("uri")
            )
            list += tool(
                name = "local_file_search",
                description = "Search lines matching a text query inside an authorized local text/Markdown file.",
                props = mapOf(
                    "uri" to strProp("Content URI of the authorized file."),
                    "query" to strProp("Case-insensitive text to search for.")
                ),
                required = listOf("uri", "query")
            )
            list += tool(
                name = "local_file_propose_edit",
                description = "Propose an edit to an authorized local text/Markdown file. Requires explicit user diff approval before saving.",
                props = mapOf(
                    "uri" to strProp("Content URI of the authorized file."),
                    "new_content" to strProp("Complete proposed updated file content."),
                    "summary" to strProp("Short human-readable summary of the proposed changes.")
                ),
                required = listOf("uri", "new_content", "summary")
            )
        }

        if (allowGmail) {
            list += tool(
                name = "gmail_list_messages",
                description = "List/search recent authorized Gmail messages (read-only).",
                props = mapOf(
                    "query" to strProp("Optional Gmail search query (e.g., 'in:inbox')."),
                    "max_results" to intProp("Maximum number of messages to return (1-15).")
                ),
                required = emptyList()
            )
            list += tool(
                name = "gmail_read_message",
                description = "Read a specific authorized Gmail message by message ID.",
                props = mapOf("message_id" to strProp("Gmail message ID.")),
                required = listOf("message_id")
            )
            list += tool(
                name = "gmail_list_drafts",
                description = "List existing Gmail drafts.",
                props = mapOf("max_results" to intProp("Maximum number of drafts (1-20).")),
                required = emptyList()
            )
            list += tool(
                name = "gmail_propose_draft",
                description = "Propose creating a new Gmail draft (never sends). Requires explicit user approval with full preview.",
                props = mapOf(
                    "to" to strProp("Recipient email address."),
                    "subject" to strProp("Email subject line."),
                    "body" to strProp("Plain-text draft body."),
                    "thread_id" to strProp("Optional Gmail threadId to reply in thread."),
                    "in_reply_to" to strProp("Optional Message-ID header of the message being replied to.")
                ),
                required = listOf("to", "subject", "body")
            )
            list += tool(
                name = "gmail_propose_draft_update",
                description = "Propose updating an existing Gmail draft by draftId (never sends). Requires user approval.",
                props = mapOf(
                    "draft_id" to strProp("Existing Gmail draft ID."),
                    "to" to strProp("Recipient email address."),
                    "subject" to strProp("Updated subject line."),
                    "body" to strProp("Updated plain-text draft body."),
                    "thread_id" to strProp("Optional Gmail threadId.")
                ),
                required = listOf("draft_id", "to", "subject", "body")
            )
        }

        if (allowDrive) {
            list += tool(
                name = "drive_list_files",
                description = "List files authorized within the granted Google Drive scope (drive.file).",
                props = mapOf("query" to strProp("Optional filename substring filter.")),
                required = emptyList()
            )
            list += tool(
                name = "drive_read_file",
                description = "Read text content of an authorized Google Drive file by file ID.",
                props = mapOf("file_id" to strProp("Google Drive file ID.")),
                required = listOf("file_id")
            )
        }

        if (allowDocs) {
            list += tool(
                name = "docs_read_document",
                description = "Read text content and revisionId of an authorized Google Doc.",
                props = mapOf("document_id" to strProp("Google Docs document ID.")),
                required = listOf("document_id")
            )
            list += tool(
                name = "docs_propose_edit",
                description = "Propose replacing exact text in an authorized Google Doc with revision check. Requires user approval.",
                props = mapOf(
                    "document_id" to strProp("Google Docs document ID."),
                    "find_text" to strProp("Exact existing text to replace."),
                    "replace_text" to strProp("Replacement text."),
                    "required_revision_id" to strProp("Revision ID from docs_read_document.")
                ),
                required = listOf("document_id", "find_text", "replace_text")
            )
        }

        if (allowSheets) {
            list += tool(
                name = "sheets_read_range",
                description = "Read values and formulas from a cell range in an authorized Google Sheet.",
                props = mapOf(
                    "spreadsheet_id" to strProp("Google Sheets spreadsheet ID."),
                    "range" to strProp("A1 notation range, e.g., 'Sheet1!A1:D10'.")
                ),
                required = listOf("spreadsheet_id", "range")
            )
            list += tool(
                name = "sheets_propose_edit",
                description = "Propose updating cells in an authorized Google Sheet. Requires before/after user approval.",
                props = mapOf(
                    "spreadsheet_id" to strProp("Google Sheets spreadsheet ID."),
                    "range" to strProp("Target A1 range, e.g., 'Sheet1!B2:C2'."),
                    "values_json" to strProp("JSON 2D array of strings, e.g., [[\"Paid\",\"2026-12-01\"]].")
                ),
                required = listOf("spreadsheet_id", "range", "values_json")
            )
        }

        if (allowCalendar) {
            list += tool(
                name = "calendar_list_calendars",
                description = "List accessible Google Calendars with timezone and accessRole.",
                props = emptyMap(),
                required = emptyList()
            )
            list += tool(
                name = "calendar_list_events",
                description = "List upcoming events from an authorized Google Calendar.",
                props = mapOf(
                    "calendar_id" to strProp("Calendar ID (default 'primary')."),
                    "time_min_iso" to strProp("ISO-8601 start timestamp, e.g. '2026-12-01T00:00:00Z'.")
                ),
                required = listOf("time_min_iso")
            )
            list += tool(
                name = "calendar_propose_event",
                description = "Propose creating a Google Calendar event. Requires user approval showing timezone, attendees, and notification effects.",
                props = mapOf(
                    "calendar_id" to strProp("Writable calendar ID (default 'primary')."),
                    "summary" to strProp("Event title."),
                    "start_iso" to strProp("Start ISO-8601 timestamp with offset."),
                    "end_iso" to strProp("End ISO-8601 timestamp with offset."),
                    "time_zone" to strProp("IANA timezone ID, e.g. 'America/Los_Angeles'."),
                    "description" to strProp("Optional event description."),
                    "attendees_csv" to strProp("Optional comma-separated attendee emails.")
                ),
                required = listOf("summary", "start_iso", "end_iso", "time_zone")
            )
        }

        // Memory proposal tool (requires approval by default)
        list += tool(
            name = "memory_propose_save",
            description = "Suggest saving a concise non-sensitive user preference or fact to local memory. Requires explicit user approval. Never store keys, passwords, or OTPs.",
            props = mapOf(
                "content" to strProp("Concise memory text."),
                "category" to strProp("Category such as Preference, Project, Schedule, Contact.")
            ),
            required = listOf("content", "category")
        )

        return list
    }

    private fun tool(
        name: String,
        description: String,
        props: Map<String, JsonObject>,
        required: List<String>,
    ): AgentToolDefinition = AgentToolDefinition(
        name = name,
        description = description,
        parametersSchema = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject {
                props.forEach { (k, v) -> put(k, v) }
            })
            put("required", buildJsonArray { required.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } })
        }
    )

    private fun strProp(desc: String): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", desc)
    }

    private fun intProp(desc: String): JsonObject = buildJsonObject {
        put("type", "integer")
        put("description", desc)
    }
}
