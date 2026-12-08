package org.hack4impact.portal.tools

import org.hack4impact.portal.adapters.AdapterProperties
import org.hack4impact.portal.resolver.Tool
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Component

data class ToolDescriptor(
	val tool: Tool,
	val name: String,
	val resourceLabel: String,
	val resourcesTitle: String,
	val order: Int,
	val projectOrder: Int,
	val namePrefix: String = "",
	val naming: NameRule? = null,
	val nameExample: String = "{chapter}-{project}-eng",
	val lowercaseNames: Boolean = false,
	val sensitive: Boolean = false,
	val hasAdminLevel: Boolean = false,
	val archiveOnClose: Boolean = false,
	val projectResources: Boolean = true,
	val accounts: Boolean = true,
	val syncs: Boolean = false,
	val link: (settings: AdapterProperties, name: String, externalId: String) -> String? = { _, _, _ -> null },
) {
	val key: String get() = tool.name.lowercase()
}

data class NameRule(val pattern: Regex, val hint: String)

@Component
class ToolRegistry(plugins: ObjectProvider<ToolDescriptor>) {
	companion object {
		val BUILT_IN: List<ToolDescriptor> = listOf(
			ToolDescriptor(
				Tool.SLACK, "Slack", "Slack", "Slack channels", order = 1, projectOrder = 1, namePrefix = "#",
				naming = NameRule(Regex("^[a-z0-9][a-z0-9_-]{0,79}$"), "lowercase letters, digits, - and _, at most 80"), lowercaseNames = true,
				archiveOnClose = true, syncs = true,
				link = { _, _, id -> "https://slack.com/app_redirect?channel=$id" },
			),
			ToolDescriptor(
				Tool.GOOGLE, "Google", "Google group", "Google groups", order = 2, projectOrder = 5,
				naming = NameRule(Regex("^[a-z0-9][a-z0-9._-]*@([a-z0-9-]+\\.)*hack4impact\\.org$"), "an address at hack4impact.org"), nameExample = "{chapter}-{project}-eng@hack4impact.org", lowercaseNames = true,
				hasAdminLevel = true, syncs = true,
				link = { _, name, _ -> name.substringBefore('@').let { local -> "https://groups.google.com/a/${name.substringAfter('@', "hack4impact.org")}/g/$local" } },
			),
			ToolDescriptor(
				Tool.GITHUB, "GitHub", "GitHub", "GitHub teams", order = 3, projectOrder = 2,
				naming = NameRule(Regex("^[a-z0-9][a-z0-9-]{0,99}$"), "lowercase letters, digits and -"), lowercaseNames = true,
				sensitive = true, hasAdminLevel = true, syncs = true,
				link = { s, name, _ -> s.github.org.trim().trim('/').substringAfterLast('/').takeIf { it.isNotEmpty() }?.let { "https://github.com/orgs/$it/teams/$name" } },
			),
			ToolDescriptor(
				Tool.NOTION, "Notion", "Notion", "Notion page", order = 4, projectOrder = 4, projectResources = false,
				link = { _, _, id -> "https://www.notion.so/${id.replace("-", "")}" },
			),
			ToolDescriptor(
				Tool.VAULTWARDEN, "Vaultwarden", "Vaultwarden", "Vaultwarden collections", order = 5, projectOrder = 3,
				naming = NameRule(Regex("^.{1,100}$"), "at most 100 characters"),
				sensitive = true, hasAdminLevel = true, syncs = true,
				link = { s, _, _ -> s.vaultwarden.baseUrl.trim().takeIf { it.isNotEmpty() }?.trimEnd('/') },
			),
			ToolDescriptor(Tool.DOCUMENSO, "Documenso", "Documenso", "Documenso", order = 6, projectOrder = 6, projectResources = false, accounts = false),
		)
	}

	val all: List<ToolDescriptor> = (BUILT_IN + plugins.orderedStream().toList()).sortedBy { it.order }.also { tools ->
		val twice = tools.groupBy { it.tool }.filterValues { it.size > 1 }.keys
		check(twice.isEmpty()) { "Tools described twice: $twice" }
		val missing = Tool.entries.filter { t -> tools.none { it.tool == t } }
		check(missing.isEmpty()) { "Tools without a ToolDescriptor (declare one next to their adapters): $missing" }
	}

	private val byKey = all.associateBy { it.key }

	operator fun get(tool: Tool): ToolDescriptor = byKey.getValue(tool.name.lowercase())

	fun find(key: String?): ToolDescriptor? = key?.let { byKey[it.lowercase()] }

	val resourceTools: List<ToolDescriptor> get() = all.filter { it.projectResources }

	val accountTools: List<ToolDescriptor> get() = all.filter { it.accounts }

	val syncTools: List<ToolDescriptor> get() = all.filter { it.syncs }

	val sensitive: Set<Tool> get() = all.filter { it.sensitive }.map { it.tool }.toSet()

	fun label(key: String, name: String) = "$name (${find(key)?.resourceLabel ?: key})"

	fun displayName(key: String, name: String) = "${find(key)?.namePrefix.orEmpty()}$name"
}
