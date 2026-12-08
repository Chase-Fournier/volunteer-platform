package org.hack4impact.portal.adapters.github

import org.hack4impact.portal.adapters.AccountRef
import org.hack4impact.portal.adapters.GrantResult
import org.hack4impact.portal.adapters.HttpJson
import org.hack4impact.portal.adapters.NotFound
import org.hack4impact.portal.adapters.Rejected
import org.hack4impact.portal.adapters.WriteAdapter
import org.hack4impact.portal.adapters.text
import org.hack4impact.portal.resolver.Access
import org.hack4impact.portal.resolver.Tool

class GitHubWriteAdapter(
	private val baseUrl: String,
	private val org: String,
	private val token: () -> String,
	private val http: HttpJson = HttpJson(Tool.GITHUB),
) : WriteAdapter {
	override val tool = Tool.GITHUB

	override fun create(name: String): String = try {
		http.postJson("$baseUrl/orgs/$org/teams", mapOf("name" to name, "privacy" to "closed"), headers()).body.text("slug")!!
	} catch (e: Rejected) {
		throw Rejected(tool, "${e.message} (a team called $name probably exists already: adopt it instead)", e.status)
	}

	override fun grant(resourceId: String, account: AccountRef, access: Access): GrantResult {
		val role = if (access == Access.ADMIN) "maintainer" else "member"
		val login = account.login ?: account.id?.let(::loginOf)
		if (login != null) {
			val state = http.putJson("$baseUrl/orgs/$org/teams/$resourceId/memberships/$login", mapOf("role" to role), headers()).body.text("state")
			return if (state == "active") GrantResult.DONE else GrantResult.INVITED
		}
		val email = account.email ?: return GrantResult.WAITING
		val teamId = http.get("$baseUrl/orgs/$org/teams/$resourceId", headers()).body.path("id").asLong()
		http.postJson("$baseUrl/orgs/$org/invitations", mapOf("email" to email, "role" to "direct_member", "team_ids" to listOf(teamId)), headers())
		return GrantResult.INVITED
	}

	override fun revoke(resourceId: String, accountId: String): GrantResult {
		val login = loginOf(accountId) ?: return GrantResult.DONE
		try {
			http.delete("$baseUrl/orgs/$org/teams/$resourceId/memberships/$login", headers())
		} catch (e: NotFound) {
		}
		return GrantResult.DONE
	}

	override fun archive(resourceId: String) {
		try {
			http.delete("$baseUrl/orgs/$org/teams/$resourceId", headers())
		} catch (e: NotFound) {
		}
	}

	private fun loginOf(accountId: String): String? = try {
		http.get("$baseUrl/user/$accountId", headers()).body.text("login")
	} catch (e: NotFound) {
		null
	}

	private fun headers() = mapOf(
		"Authorization" to "Bearer ${token()}",
		"Accept" to "application/vnd.github+json",
		"X-GitHub-Api-Version" to "2022-11-28",
	)
}
