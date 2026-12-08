package org.hack4impact.portal.resolver

import java.util.UUID

data class Membership(val personId: UUID, val resourceId: UUID, val access: Access)

data class AccessChange(val grant: Grant, val from: Access)

data class Removal(val personId: UUID, val resourceId: UUID, val access: Access, val previousReasons: List<Reason>)

data class Plan(
	val adds: List<Grant>,
	val changes: List<AccessChange>,
	val removals: List<Removal>,
	val drift: List<Membership>,
) {
	val isEmpty get() = adds.isEmpty() && changes.isEmpty() && removals.isEmpty()

	val lowerings get() = changes.filter { it.grant.access < it.from }
}

object Planner {

	fun plan(
		desired: Resolution, actual: Collection<Membership>, previous: Map<Pair<UUID, UUID>, List<Reason>>, applied: Map<Pair<UUID, UUID>, Access> = emptyMap(),
	): Plan {
		val have = actual.associateBy { it.personId to it.resourceId }
		val want = desired.grants.associateBy { it.personId to it.resourceId }
		val adds = desired.grants.filter { (it.personId to it.resourceId) !in have }
		val changes = mutableListOf<AccessChange>()
		val above = mutableListOf<Membership>()
		for (grant in desired.grants) {
			val current = have[grant.personId to grant.resourceId] ?: continue
			when {
				current.access == grant.access -> {}
				grant.access > current.access -> changes += AccessChange(grant, current.access)
				applied[grant.personId to grant.resourceId]?.let { it >= current.access } == true -> changes += AccessChange(grant, current.access)
				else -> above += current
			}
		}
		val (removable, drift) = have.filterKeys { it !in want }.values.partition { !previous[it.personId to it.resourceId].isNullOrEmpty() }
		val order = compareBy<Membership>({ it.personId }, { it.resourceId })
		return Plan(
			adds = adds,
			changes = changes,
			removals = removable.sortedWith(order).map { Removal(it.personId, it.resourceId, it.access, previous.getValue(it.personId to it.resourceId)) },
			drift = (drift + above).sortedWith(order),
		)
	}
}
