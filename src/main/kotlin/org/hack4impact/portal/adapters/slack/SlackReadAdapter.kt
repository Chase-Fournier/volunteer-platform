package org.hack4impact.portal.adapters.slack

import org.hack4impact.portal.adapters.AccountState
import org.hack4impact.portal.adapters.AdapterException
import org.hack4impact.portal.adapters.AuthFailed
import org.hack4impact.portal.adapters.HttpJson
import org.hack4impact.portal.adapters.NotFound
import org.hack4impact.portal.adapters.RateLimited
import org.hack4impact.portal.adapters.ReadAdapter
import org.hack4impact.portal.adapters.Rejected
import org.hack4impact.portal.adapters.ResourceMember
import org.hack4impact.portal.adapters.ToolAccount
import org.hack4impact.portal.adapters.ToolResource
import org.hack4impact.portal.adapters.text
import org.hack4impact.portal.resolver.Access
import org.hack4impact.portal.resolver.Tool
import tools.jackson.databind.JsonNode
import java.time.Duration

class SlackReadAdapter(
	private val baseUrl: String,
	private val token: () -> String,
	private val http: HttpJson = HttpJson(Tool.SLACK),
	private val pageSize: Int = 200,
) : ReadAdapter {
	override val tool = Tool.SLACK

	@Volatile
	private var bots: Set<String> = setOf("USLACKBOT")

	override fun accounts(): List<ToolAccount> {
		val (botUsers, people) = pages("users.list", "members").partition { it.path("is_bot").asBoolean() || it.text("id") == "USLACKBOT" }
		bots = botUsers.mapNotNull { it.text("id") }.toSet() + "USLACKBOT"
		return people
			.map {
				val profile = it.path("profile")
				ToolAccount(
					it.text("id"), it.text("name"), profile.text("email"), profile.text("real_name"),
					if (it.path("deleted").asBoolean()) AccountState.SUSPENDED else AccountState.ACTIVE,
				)
			}
	}

	override fun resources(): List<ToolResource> =
		pages("conversations.list?types=public_channel,private_channel&exclude_archived=false", "channels")
			.map { ToolResource(it.text("id")!!, it.text("name")!!, it.path("is_archived").asBoolean()) }

	override fun members(resourceId: String): List<ResourceMember> =
		pages("conversations.members?channel=${HttpJson.encode(resourceId)}", "members")
			.filterNot { it.asString() in bots }
			.map { ResourceMember(it.asString(), Access.WRITE) }

	private fun pages(method: String, field: String): List<JsonNode> {
		val items = mutableListOf<JsonNode>()
		var cursor = ""
		do {
			val url = "$baseUrl/$method${if ('?' in method) "&" else "?"}limit=$pageSize" + (if (cursor.isEmpty()) "" else "&cursor=${HttpJson.encode(cursor)}")
			val body = http.get(url, mapOf("Authorization" to "Bearer ${token()}")).body
			if (!body.path("ok").asBoolean()) throw slackError(tool, method, body.text("error") ?: "unknown_error")
			body.path(field).forEach { items.add(it) }
			cursor = body.path("response_metadata").text("next_cursor").orEmpty()
		} while (cursor.isNotEmpty())
		return items
	}

}

internal fun slackError(tool: Tool, method: String, code: String): AdapterException = when (code) {
	"invalid_auth", "not_authed", "account_inactive", "token_revoked", "token_expired", "missing_scope" ->
		AuthFailed(tool, "$method: $code")
	"no_permission" -> Rejected(tool, "$method: no_permission")
	"ratelimited" -> RateLimited(tool, Duration.ofSeconds(60))
	"channel_not_found" -> NotFound(tool, method)
	"name_taken" -> Rejected(tool, "$method: name_taken (probably an existing channel the portal can't see, often a private one: invite the portal's Slack app to it and adopt it)")
	else -> Rejected(tool, "$method: $code")
}
