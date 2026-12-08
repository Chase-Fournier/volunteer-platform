package org.hack4impact.portal

import org.hack4impact.portal.db.tables.references.TOOL_SETTING
import org.hack4impact.portal.tools.ToolRegistry
import org.jooq.DSLContext

fun DSLContext.emptyPortalTables() {
	val keep = setOf("flyway_schema_history")
	val tables = fetch("SELECT tablename FROM pg_tables WHERE schemaname = 'portal'").map { it.get(0, String::class.java) } - keep
	var attempt = 0
	while (true) {
		try {
			execute("TRUNCATE " + tables.joinToString { "portal.\"$it\"" } + " CASCADE")
			break
		} catch (e: org.springframework.dao.PessimisticLockingFailureException) {
			if (++attempt >= 5) throw e
			Thread.sleep(200L * attempt)
		}
	}
	execute(
		"""
		INSERT INTO portal.resource_template (position, tool, name_pattern, access_level, requires_agreement, tags) VALUES
			(1, 'slack', '{chapter}-{project}', 'write', false, '{main}'),
			(2, 'google', '{chapter}-{project}@hack4impact.org', 'write', false, '{main}'),
			(3, 'github', '{chapter}-{project}', 'write', true, '{eng}'),
			(4, 'vaultwarden', '{chapter}-{project}', 'write', true, '{eng}')
		""".trimIndent(),
	)
	ToolRegistry.BUILT_IN.filter { it.syncs }.forEach { insertInto(TOOL_SETTING).set(TOOL_SETTING.TOOL, it.key).execute() }
}
