package org.hack4impact.portal.adapters

import org.hack4impact.portal.resolver.Access
import org.hack4impact.portal.resolver.Tool

data class AccountRef(
	val id: String?,
	val login: String? = null,
	val email: String? = null,
	val person: java.util.UUID? = null,
	val name: String? = null,
)

enum class GrantResult {
	DONE, INVITED, WAITING,

	QUEUED,
}

interface WriteAdapter {
	val tool: Tool

	fun create(name: String): String

	fun grant(resourceId: String, account: AccountRef, access: Access): GrantResult

	fun revoke(resourceId: String, accountId: String): GrantResult

	fun archive(resourceId: String)

	fun confirmPending(managedResourceIds: Set<String>): Int = 0
}
