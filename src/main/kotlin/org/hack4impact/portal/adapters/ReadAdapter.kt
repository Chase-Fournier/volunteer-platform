package org.hack4impact.portal.adapters

import org.hack4impact.portal.resolver.Access
import org.hack4impact.portal.resolver.Tool
import java.time.Duration

interface ReadAdapter {
	val tool: Tool

	fun accounts(): List<ToolAccount>

	fun resources(): List<ToolResource>

	fun members(resourceId: String): List<ResourceMember>
}

data class ToolAccount(
	val externalId: String?,
	val login: String?,
	val email: String?,
	val name: String?,
	val state: AccountState,
)

enum class AccountState { ACTIVE, INVITED, ACCEPTED, SUSPENDED }

data class ToolResource(val externalId: String, val name: String, val archived: Boolean = false)

data class ResourceMember(val accountId: String, val access: Access, val login: String? = null, val implicit: Boolean = false)

sealed class AdapterException(val tool: Tool, message: String, cause: Throwable? = null) : RuntimeException("$tool: $message", cause) {
	abstract val retryable: Boolean
}

class RateLimited(tool: Tool, val retryAfter: Duration) : AdapterException(tool, "rate limited, retry after ${retryAfter.seconds}s") {
	override val retryable = true
}

class Unavailable(tool: Tool, message: String, cause: Throwable? = null) : AdapterException(tool, message, cause) {
	override val retryable = true
}

class AuthFailed(tool: Tool, message: String) : AdapterException(tool, message) {
	override val retryable = false
}

class NotFound(tool: Tool, what: String) : AdapterException(tool, "not found: $what") {
	override val retryable = false
}

class Rejected(tool: Tool, message: String, val status: Int? = null) : AdapterException(tool, message) {
	override val retryable = false
}
