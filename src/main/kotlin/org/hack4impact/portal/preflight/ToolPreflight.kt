package org.hack4impact.portal.preflight

import org.hack4impact.portal.resolver.Tool

interface ToolPreflight {
	val tool: Tool

	fun checks(): List<Check>
}
