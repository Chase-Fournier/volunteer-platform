package org.hack4impact.portal.sync

import org.hack4impact.portal.adapters.ReadAdapter
import org.hack4impact.portal.db.tables.references.RESOURCE
import org.jooq.DSLContext
import org.jooq.impl.DSL
import org.springframework.stereotype.Component
import java.util.UUID

@Component
class SyncScope(private val dsl: DSLContext, private val adapters: List<ReadAdapter>) {
	fun untouched(tool: String? = null): Set<UUID> =
		dsl.select(RESOURCE.ID).from(RESOURCE)
			.where(
				tool?.let { RESOURCE.TOOL.eq(it) } ?: DSL.noCondition(),
				RESOURCE.MANAGED.eq("unmanaged").or(RESOURCE.EXISTS_IN_TOOL_AT.isNotNull.and(RESOURCE.EXTERNAL_ID.isNull)),
			)
			.fetch(RESOURCE.ID).filterNotNull().toSet()

	fun connected(tool: String): Boolean = adapters.any { it.tool.name.equals(tool, ignoreCase = true) }
}
