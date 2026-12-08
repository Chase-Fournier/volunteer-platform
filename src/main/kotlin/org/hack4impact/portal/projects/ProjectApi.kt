package org.hack4impact.portal.projects

import org.hack4impact.portal.chapters.PlannedChange
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

data class ProjectSummary(
	val id: UUID,
	val name: String,
	val slug: String,
	val status: String,
	val type: String?,
	val tags: List<String>,
	val term: String?,
	val partner: String?,
	val members: Int,
	val resources: Int,
	val updatedAt: OffsetDateTime,
)

data class ProjectDetail(
	val id: UUID,
	val name: String,
	val slug: String,
	val status: String,
	val type: String?,
	val tags: List<String>,
	val termId: UUID?,
	val term: String?,
	val partnerId: UUID?,
	val partner: String?,
	val pastProjectId: UUID?,
	val startsOn: LocalDate?,
	val endsOn: LocalDate?,
	val members: List<ProjectMemberRow>,
	val resources: List<ProjectResourceRow>,
	val agreementsSigned: Int,
	val preview: AccessPreview,
	val planned: List<PlannedChange>,
	val lastDryRunAt: OffsetDateTime?,
	val plannedOutOfDate: Boolean,
	val activity: List<ActivityItem>,
	val activityMore: Boolean,
	val canEdit: Boolean,
	val canEditTeam: Boolean,
)

data class ProjectMemberRow(
	val personId: UUID,
	val name: String,
	val email: String?,
	val status: String,
	val roleId: UUID,
	val role: String,
	val isLead: Boolean,
	val agreementStatus: String,
	val agreement: MemberAgreement? = null,
)

data class MemberAgreement(
	val id: UUID,
	val status: String,
	val sentAt: OffsetDateTime?,
	val signedAt: OffsetDateTime?,
	val reminders: Int,
	val hasPdf: Boolean,
	val error: String?,
	val declineReason: String?,
)

data class ProjectResourceRow(
	val resourceId: UUID,
	val tool: String,
	val name: String,
	val state: String,
	val managed: String,
	val audience: String,
	val roleId: UUID?,
	val role: String?,
	val access: String,
	val requiresAgreement: Boolean,
	val tags: List<String>,
	val sharedWith: List<String>,
	val existsInTool: Boolean,
	val getting: Int,
	val awaitingAgreement: Int,
	val url: String? = null,
	val sync: ResourceSync = ResourceSync(),
)

data class ResourceSync(val inSync: Int = 0, val waitingOnMember: Int = 0, val manualTask: Int = 0, val pending: Int = 0, val failing: Int = 0)

data class AccessPreview(val people: Int, val grants: Int, val awaitingAgreement: Int, val asIfActive: Boolean)

data class ProjectRoleOption(val id: UUID, val name: String, val isLead: Boolean)

data class TermOption(val id: UUID, val label: String)

data class ChapterResourceOption(val id: UUID, val tool: String, val name: String, val state: String, val projects: List<String>)

data class ProjectInput(
	val name: String,
	val slug: String? = null,
	val type: String? = null,
	val tags: List<String> = emptyList(),
	val termId: UUID? = null,
	val partnerId: UUID? = null,
	val pastProjectId: UUID? = null,
	val startsOn: LocalDate? = null,
	val endsOn: LocalDate? = null,
)

data class StatusChange(val status: String)

data class MemberInput(val personId: UUID, val roleId: UUID? = null)

data class TeamCandidate(val personId: UUID, val name: String, val status: String)

data class MemberRoleInput(val roleId: UUID? = null)

data class ResourceInput(
	val resourceId: UUID? = null,
	val tool: String? = null,
	val name: String? = null,
	val audience: String = "team",
	val roleId: UUID? = null,
	val access: String = "write",
	val requiresAgreement: Boolean = false,
	val tags: List<String>? = null,
)

data class PartnerOption(val id: UUID, val name: String, val website: String?)

data class PartnerInput(val name: String, val website: String? = null)

data class PastProject(val id: UUID, val name: String)
