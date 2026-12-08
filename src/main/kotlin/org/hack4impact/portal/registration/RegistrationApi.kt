package org.hack4impact.portal.registration

import java.time.OffsetDateTime
import java.util.UUID

data class QuestionView(val id: UUID, val label: String, val kind: String, val options: List<String>, val required: Boolean)

data class ApplyChapter(
	val code: String,
	val name: String,
	val emailDomains: List<String>,
	val questions: List<QuestionView>,
	val applicationsOpen: Boolean,
	val applicationUrl: String?,
)

data class CodeRequest(val email: String)

data class VerifyRequest(val email: String, val code: String)

data class TokenRequest(val token: String)

data class Details(
	val firstName: String? = null,
	val lastName: String? = null,
	val preferredName: String? = null,
	val personalEmail: String? = null,
	val graduationYear: Int? = null,
	val graduationSeason: String? = null,
	val major: String? = null,
	val degreeType: String? = null,
	val roleInterest: String? = null,
	val stillActive: Boolean? = null,
)

data class DetailsInput(val details: Details, val answers: Map<String, String> = emptyMap())

data class ApplicantView(
	val kind: String,
	val status: String,
	val chapter: ApplyChapter,
	val schoolEmail: String?,
	val emailVerified: Boolean,
	val githubLogin: String?,
	val githubConfigured: Boolean,
	val details: Details,
	val answers: Map<String, String>,
	val missing: List<String>,
	val declineReason: String?,
	val account: String?,
	val agreements: List<org.hack4impact.portal.agreements.ApplicantAgreement> = emptyList(),
)

data class AgreementStart(val url: String)

data class MatchView(val personId: UUID, val name: String, val status: String, val chapters: List<String>, val why: List<String>, val account: String? = null)

data class RegistrationSummary(
	val id: UUID,
	val kind: String,
	val status: String,
	val name: String,
	val schoolEmail: String?,
	val githubLogin: String?,
	val graduationYear: Int?,
	val graduationSeason: String?,
	val major: String?,
	val degreeType: String?,
	val roleInterest: String?,
	val matchStatus: String?,
	val matches: List<MatchView>,
	val answers: Map<String, String>,
	val githubChanged: Boolean,
	val submittedAt: OffsetDateTime?,
	val decidedAt: OffsetDateTime?,
	val declineReason: String?,
)

data class ApproveInput(val personId: UUID? = null, val secondAccount: Boolean = false)

data class DeclineInput(val reason: String)

data class QuestionInput(val label: String, val kind: String = "text", val options: List<String> = emptyList(), val required: Boolean = false)

data class RegistrationSettings(
	val questions: List<QuestionView>,
	val googleDomain: String,
	val googleOrgUnit: String?,
	val applicationsOpen: Boolean,
	val applicationUrl: String?,
	val canEditQuestions: Boolean,
	val canEditAccounts: Boolean,
)

data class RegistrationSettingsInput(
	val questions: List<QuestionInput>,
	val googleDomain: String? = null,
	val googleOrgUnit: String? = null,
	val applicationsOpen: Boolean? = null,
	val applicationUrl: String? = null,
)

data class RosterInput(val csv: String)

data class RosterInviteView(val id: UUID, val name: String, val schoolEmail: String, val status: String, val createdAt: OffsetDateTime, val expiresAt: OffsetDateTime)

data class RosterResult(val invited: Int, val skipped: List<String>, val invites: List<RosterInviteView>)

data class ClaimPreview(val eligible: Int, val alreadySent: Int, val withoutEmail: Int)

data class ClaimSend(val chapter: String? = null, val limit: Int = 200)

data class ClaimSent(val addresses: Int, val expiresAt: java.time.OffsetDateTime)
