package org.hack4impact.portal.resolver

import java.util.UUID

enum class PersonStatus { APPLICANT, ACTIVE, ALUMNI, REMOVAL_REQUESTED, REMOVED }

enum class Tool {
	GOOGLE, GITHUB, SLACK, NOTION, VAULTWARDEN, DOCUMENSO;

	companion object {
		fun fromKey(key: String?): Tool? = key?.let { k -> entries.firstOrNull { it.name.equals(k, ignoreCase = true) } }
	}
}

enum class Access { READ, WRITE, ADMIN }

enum class ChapterRole { LEAD, CO_LEAD, VIEWER }

enum class ProjectStatus { DRAFT, ACTIVE, PAUSED, CLOSED }

data class Person(
	val id: UUID,
	val status: PersonStatus,
	val chapters: Set<UUID>,
	val chapterRoles: Set<ChapterRoleAssignment> = emptySet(),
)

data class ChapterRoleAssignment(val chapterId: UUID, val role: ChapterRole, val title: String? = null)

data class Project(val id: UUID, val chapterId: UUID, val status: ProjectStatus, val tags: Set<String> = emptySet())

data class ProjectRole(val id: UUID, val isLead: Boolean)

data class ProjectMember(val projectId: UUID, val personId: UUID, val roleId: UUID?, val agreementSigned: Boolean)

data class Resource(
	val id: UUID,
	val tool: Tool,
	val chapterId: UUID?,
	val tags: Set<String> = emptySet(),
	val archived: Boolean = false,
)

sealed interface Audience {
	data object Team : Audience
	data class Role(val roleId: UUID) : Audience
	data object Leads : Audience
}

data class ProjectResource(
	val projectId: UUID,
	val resourceId: UUID,
	val audience: Audience,
	val access: Access,
	val requiresAgreement: Boolean = false,
)

enum class ChapterAudience { MEMBERS, LEADS }

data class ChapterResource(val chapterId: UUID, val resourceId: UUID, val audience: ChapterAudience, val access: Access)

data class Rule(
	val id: UUID,
	val chapterId: UUID?,
	val who: Who,
	val projects: ProjectScope,
	val resources: ResourceScope,
	val access: Access,
	val tools: Set<Tool> = emptySet(),
	val enabled: Boolean = true,
)

data class Who(
	val statuses: Set<PersonStatus> = setOf(PersonStatus.ACTIVE),
	val everyone: Boolean = false,
	val chapterRoles: Set<ChapterRole> = emptySet(),
	val titles: Set<String> = emptySet(),
	val projectRoles: Set<UUID> = emptySet(),
	val people: Set<UUID> = emptySet(),
)

sealed interface ProjectScope {
	data object None : ProjectScope
	data object All : ProjectScope
	data class Ids(val ids: Set<UUID>) : ProjectScope
	data class Tags(val tags: Set<String>) : ProjectScope
}

sealed interface ResourceScope {
	data class Ids(val ids: Set<UUID>) : ResourceScope
	data class Tags(val tags: Set<String>) : ResourceScope
}

data class World(
	val people: List<Person>,
	val projects: List<Project> = emptyList(),
	val projectRoles: List<ProjectRole> = emptyList(),
	val members: List<ProjectMember> = emptyList(),
	val resources: List<Resource> = emptyList(),
	val projectResources: List<ProjectResource> = emptyList(),
	val chapterResources: List<ChapterResource> = emptyList(),
	val rules: List<Rule> = emptyList(),
	val sensitiveTools: Set<Tool>,
)

sealed interface Reason {
	data class ChapterMember(val chapterId: UUID) : Reason
	data class ChapterLead(val chapterId: UUID) : Reason
	data class ProjectMember(val projectId: UUID) : Reason
	data class FromRule(val ruleId: UUID) : Reason
	data class NationalDefault(val ruleId: UUID) : Reason
}

data class Grant(val personId: UUID, val resourceId: UUID, val access: Access, val reasons: List<Reason>)

data class Withheld(val personId: UUID, val resourceId: UUID, val why: WithheldReason)

sealed interface WithheldReason {
	data class AwaitingAgreement(val projectId: UUID) : WithheldReason
	data class OtherChapter(val chapterId: UUID) : WithheldReason
	data object SensitiveNeedsProject : WithheldReason
}

data class Resolution(val grants: List<Grant>, val withheld: List<Withheld>)
