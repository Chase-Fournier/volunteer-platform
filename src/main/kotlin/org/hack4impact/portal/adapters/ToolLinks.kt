package org.hack4impact.portal.adapters

import org.hack4impact.portal.tools.ToolRegistry
import org.springframework.stereotype.Component

@Component
class ToolLinks(private val adapters: AdapterProperties, private val tools: ToolRegistry) {
	fun url(tool: String, name: String, externalId: String?): String? {
		externalId ?: return null
		return tools.find(tool)?.link?.invoke(adapters, name, externalId)
	}
}
