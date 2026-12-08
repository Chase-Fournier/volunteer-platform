package org.hack4impact.portal.sync

import org.hack4impact.portal.adapters.AdapterException
import org.hack4impact.portal.adapters.Rejected
import org.hack4impact.portal.adapters.ToolResource
import org.hack4impact.portal.db.tables.references.RESOURCE
import org.hack4impact.portal.national.AdminQueue
import org.hack4impact.portal.resolver.Tool
import org.jooq.DSLContext
import org.springframework.stereotype.Component
import java.time.OffsetDateTime
import java.util.UUID

@Component
class ExistingResources(private val dsl: DSLContext, private val queue: AdminQueue) {
	companion object {
		fun normalize(s: String) = s.trim().trimStart('#').lowercase().replace(Regex("[\\s_]+"), "-").trim('-')

		fun find(tool: Tool, name: String, listing: List<ToolResource>): ToolResource? {
			val wanted = normalize(name)
			return listing.firstOrNull { r ->
				when (tool) {
					Tool.GOOGLE -> normalize(r.externalId) == wanted
					Tool.GITHUB -> normalize(r.externalId) == wanted || normalize(r.name) == wanted
					else -> normalize(r.name) == wanted
				}
			}
		}

		fun nameOf(tool: Tool, found: ToolResource) = if (tool == Tool.GOOGLE || tool == Tool.GITHUB) found.externalId else found.name

		fun alreadyExists(e: AdapterException): Boolean =
			e is Rejected && (e.status == 409 || (e.status == 422 && e.tool == Tool.GITHUB) || "name_taken" in e.message.orEmpty() || "already exists" in e.message.orEmpty())
	}

	fun record(tool: Tool, resourceId: UUID, name: String, foundExternalId: String?): Boolean {
		val updated = dsl.update(RESOURCE)
			.set(RESOURCE.EXISTS_IN_TOOL_AT, OffsetDateTime.now()).set(RESOURCE.FOUND_EXTERNAL_ID, foundExternalId)
			.where(RESOURCE.ID.eq(resourceId), RESOURCE.EXISTS_IN_TOOL_AT.isNull).execute()
		if (updated == 0) return false
		queue.resourceExists(tool, resourceId, name, foundExternalId != null)
		return true
	}
}
