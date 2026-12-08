package org.hack4impact.portal.chapters

import java.util.UUID

data class Me(
	val email: String,
	val name: String?,
	val personId: UUID?,
	val nationalAdmin: Boolean,
	val chapters: List<ChapterRef>,
)

data class ChapterRef(val id: UUID, val code: String, val name: String, val role: String)

data class ChapterOverview(
	val id: UUID,
	val code: String,
	val name: String,
	val status: String,
	val role: String,
	val stats: ChapterStats,
	val registrationLink: String,
)

data class ChapterStats(val activeMembers: Int, val alumni: Int, val waitingApplications: Int, val leads: Int)

data class MemberRow(
	val personId: UUID,
	val name: String,
	val email: String?,
	val status: String,
	val kind: String,
	val chapterRole: String?,
	val title: String?,
	val accounts: List<AccountSummary>,
	val claimed: Boolean,
	val claimable: Boolean = false,
	val claimLinkSentAt: java.time.OffsetDateTime? = null,
)

data class AccountSummary(val tool: String, val state: String)
