package org.hack4impact.portal.memberdb

import org.hack4impact.portal.auth.Viewer
import org.hack4impact.portal.auth.Viewers
import org.hack4impact.portal.db.tables.references.AUDIT_EVENT
import org.hack4impact.portal.db.tables.references.CHAPTER_ROLE
import org.hack4impact.portal.db.tables.references.MEMBER_DB_LEADERSHIP_WRITE
import org.hack4impact.portal.db.tables.references.MEMBER_DB_PROJECT_WRITE
import org.hack4impact.portal.db.tables.references.PROJECT
import org.hack4impact.portal.db.tables.references.MEMBER_DB_DRIFT
import org.hack4impact.portal.db.tables.references.MEMBER_DB_STATE
import org.hack4impact.portal.db.tables.references.MEMBER_DB_WRITE
import org.hack4impact.portal.db.tables.references.PERSON
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.http.HttpStatus
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

data class MemberDbStatus(
	val configured: Boolean,
	val writeSwitch: Boolean,
	val scheduledPull: Boolean,
	val dryRun: Boolean,
	val paused: Boolean,
	val pauseReason: String?,
	val lastPullAt: OffsetDateTime?,
	val lastPullStatus: String?,
	val lastPullError: String?,
	val waiting: List<MemberDbWriteRow>,
	val failed: List<MemberDbWriteRow>,
	val drift: List<MemberDbDriftRow>,
	val projectsEnabled: Boolean = false,
	val projectWrites: List<MemberDbQueueRow> = emptyList(),
	val leadershipWrites: List<MemberDbQueueRow> = emptyList(),
)

data class MemberDbQueueRow(
	val id: UUID,
	val name: String,
	val state: String,
	val requestedAt: OffsetDateTime,
	val attempts: Int,
	val nextTryAt: OffsetDateTime?,
	val lastError: String?,
	val waitingOn: List<String>,
)

data class MemberDbWriteRow(val personId: UUID, val name: String, val requestedAt: OffsetDateTime, val attempts: Int, val nextTryAt: OffsetDateTime?, val lastError: String?)

data class MemberDbDriftRow(val personId: UUID, val name: String, val field: String, val portalValue: String?, val memberDbValue: String?, val since: OffsetDateTime)

data class MemberDbChange(val dryRun: Boolean, val paused: Boolean, val reason: String? = null, val projectsEnabled: Boolean? = null)

data class MemberDbWritePreview(val fields: Map<String, String?>, val notes: List<String>, val waitingOn: List<String>)

data class MemberDbPreview(val newVolunteer: Boolean, val fields: Map<String, String?>, val notes: List<String>)

@RestController
@RequestMapping("/api/national/member-db")
class MemberDbController(
	private val viewers: Viewers,
	private val dsl: DSLContext,
	private val memberDb: MemberDb,
	private val properties: MemberDbProperties,
	private val writer: MemberDbWriter,
	private val pull: MemberDbPull,
	private val writes: MemberDbWrites,
	private val projectWriter: MemberDbProjectWriter,
) {
	private val json = JsonMapper.builder().build()

	private fun national(user: OidcUser): Viewer = viewers.of(user).also { if (!it.nationalAdmin) throw AccessDeniedException("National admins only") }

	@GetMapping
	fun status(@AuthenticationPrincipal user: OidcUser): MemberDbStatus {
		national(user)
		return status()
	}

	@PutMapping
	fun change(@AuthenticationPrincipal user: OidcUser, @RequestBody change: MemberDbChange): MemberDbStatus {
		val viewer = national(user)
		if (!change.dryRun && !properties.write) {
			throw ResponseStatusException(HttpStatus.CONFLICT, "The write switch (PORTAL_MEMBERDB_WRITE) isn't set on this server, so it stays in dry run")
		}
		val reason = change.reason?.trim()?.ifEmpty { null }
		if (change.paused && reason == null) throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Say why it's paused")
		val wasEnabled = dsl.select(MEMBER_DB_STATE.PROJECTS_ENABLED).from(MEMBER_DB_STATE).fetchOne()?.value1() == true
		val enabled = change.projectsEnabled ?: wasEnabled
		dsl.insertInto(MEMBER_DB_STATE).set(MEMBER_DB_STATE.ID, true).set(MEMBER_DB_STATE.DRY_RUN, change.dryRun).set(MEMBER_DB_STATE.PAUSED, change.paused)
			.set(MEMBER_DB_STATE.PAUSE_REASON, if (change.paused) reason else null).set(MEMBER_DB_STATE.PROJECTS_ENABLED, enabled)
			.onConflict(MEMBER_DB_STATE.ID).doUpdate()
			.set(MEMBER_DB_STATE.DRY_RUN, change.dryRun).set(MEMBER_DB_STATE.PAUSED, change.paused).set(MEMBER_DB_STATE.PAUSE_REASON, if (change.paused) reason else null)
			.set(MEMBER_DB_STATE.PROJECTS_ENABLED, enabled)
			.execute()
		val backfilled = if (enabled && !wasEnabled) writes.requestAllLeadership() else 0
		audit(viewer, "member_db.settings", mapOf("dryRun" to change.dryRun, "paused" to change.paused, "reason" to reason, "projectsEnabled" to enabled, "leadsQueued" to backfilled))
		return status()
	}

	@PostMapping("/pull")
	fun pullNow(@AuthenticationPrincipal user: OidcUser): PullResult {
		val viewer = national(user)
		if (!memberDb.configured) throw ResponseStatusException(HttpStatus.CONFLICT, "The member database isn't configured on this server (MEMBER_DB_URL)")
		audit(viewer, "member_db.pull", emptyMap())
		return pull.pull(force = true)
	}

	@PostMapping("/writes/{personId}/retry")
	fun retry(@AuthenticationPrincipal user: OidcUser, @PathVariable personId: UUID): MemberDbStatus {
		val viewer = national(user)
		if (!dsl.fetchExists(MEMBER_DB_WRITE, MEMBER_DB_WRITE.PERSON_ID.eq(personId))) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Nothing to write for them")
		writes.request(personId)
		audit(viewer, "member_db.retry", mapOf("person" to personId.toString()))
		return status()
	}

	@GetMapping("/writes/{personId}/preview")
	fun preview(@AuthenticationPrincipal user: OidcUser, @PathVariable personId: UUID): MemberDbPreview {
		national(user)
		if (!memberDb.configured) throw ResponseStatusException(HttpStatus.CONFLICT, "The member database isn't configured on this server (MEMBER_DB_URL)")
		val plan = try {
			writer.plan(personId)
		} catch (e: MemberDbConflict) {
			throw ResponseStatusException(HttpStatus.CONFLICT, e.message)
		}
		return MemberDbPreview(plan.newVolunteer, plan.fields, plan.notes)
	}

	@GetMapping("/projects/{id}/preview")
	fun previewProject(@AuthenticationPrincipal user: OidcUser, @PathVariable id: UUID): MemberDbWritePreview {
		national(user)
		if (!dsl.fetchExists(PROJECT, PROJECT.ID.eq(id))) throw ResponseStatusException(HttpStatus.NOT_FOUND, "No such project")
		return preview { projectWriter.planProject(id, preview = true).let { MemberDbWritePreview(it.fields, listOfNotNull(it.skip) + it.notes, emptyList()) } }
	}

	@PostMapping("/projects/{id}/retry")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	fun retryProject(@AuthenticationPrincipal user: OidcUser, @PathVariable id: UUID) {
		val viewer = national(user)
		if (!dsl.fetchExists(MEMBER_DB_PROJECT_WRITE, MEMBER_DB_PROJECT_WRITE.PROJECT_ID.eq(id))) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Nothing to write for that project")
		writes.requestProject(id)
		audit(viewer, "member_db.retry_project", mapOf("project" to id.toString()))
	}

	@GetMapping("/leadership/{chapterRoleId}/preview")
	fun previewLeadership(@AuthenticationPrincipal user: OidcUser, @PathVariable chapterRoleId: UUID): MemberDbWritePreview {
		national(user)
		if (!dsl.fetchExists(CHAPTER_ROLE, CHAPTER_ROLE.ID.eq(chapterRoleId))) throw ResponseStatusException(HttpStatus.NOT_FOUND, "No such chapter role")
		return preview { projectWriter.planLeadership(chapterRoleId, preview = true).let { MemberDbWritePreview(it.fields, listOfNotNull(it.skip), emptyList()) } }
	}

	@PostMapping("/leadership/{chapterRoleId}/retry")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	fun retryLeadership(@AuthenticationPrincipal user: OidcUser, @PathVariable chapterRoleId: UUID) {
		val viewer = national(user)
		if (!dsl.fetchExists(MEMBER_DB_LEADERSHIP_WRITE, MEMBER_DB_LEADERSHIP_WRITE.CHAPTER_ROLE_ID.eq(chapterRoleId))) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Nothing to write for that role")
		writes.requestLeadership(chapterRoleId)
		audit(viewer, "member_db.retry_leadership", mapOf("chapterRole" to chapterRoleId.toString()))
	}

	private fun preview(plan: () -> MemberDbWritePreview): MemberDbWritePreview {
		if (!memberDb.configured) throw ResponseStatusException(HttpStatus.CONFLICT, "The member database isn't configured on this server (MEMBER_DB_URL)")
		return try {
			plan()
		} catch (e: WaitingOnPeople) {
			MemberDbWritePreview(emptyMap(), listOf("Waiting for these people's own records to be written first"), names(e.people))
		} catch (e: MemberDbConflict) {
			throw ResponseStatusException(HttpStatus.CONFLICT, e.message)
		}
	}

	private fun names(ids: Collection<UUID>): List<String> =
		if (ids.isEmpty()) emptyList() else dsl.select(PERSON.FIRST_NAME, PERSON.LAST_NAME, PERSON.PREFERRED_NAME).from(PERSON).where(PERSON.ID.`in`(ids))
			.fetch { "${it.value3()?.takeIf { p -> p.isNotBlank() } ?: it.value1()} ${it.value2()}" }.sorted()

	private fun waitingOn(value: JSONB?): List<String> =
		value?.let { names(json.readTree(it.data()).toList().map { n -> UUID.fromString(n.asString()) }) }.orEmpty()

	private fun status(): MemberDbStatus {
		val state = dsl.selectFrom(MEMBER_DB_STATE).fetchOne()
		val name = { first: String?, last: String?, preferred: String? -> "${preferred?.takeIf { it.isNotBlank() } ?: first} $last" }
		val rows = dsl.select(MEMBER_DB_WRITE.PERSON_ID, PERSON.FIRST_NAME, PERSON.LAST_NAME, PERSON.PREFERRED_NAME, MEMBER_DB_WRITE.STATE,
			MEMBER_DB_WRITE.REQUESTED_AT, MEMBER_DB_WRITE.ATTEMPTS, MEMBER_DB_WRITE.NEXT_TRY_AT, MEMBER_DB_WRITE.LAST_ERROR)
			.from(MEMBER_DB_WRITE).join(PERSON).on(PERSON.ID.eq(MEMBER_DB_WRITE.PERSON_ID))
			.where(MEMBER_DB_WRITE.STATE.`in`("pending", "failed")).orderBy(MEMBER_DB_WRITE.REQUESTED_AT).limit(500).fetch()
		val toRow = { r: org.jooq.Record9<UUID?, String?, String?, String?, String?, OffsetDateTime?, Int?, OffsetDateTime?, String?> ->
			MemberDbWriteRow(r.value1()!!, name(r.value2(), r.value3(), r.value4()), r.value6()!!, r.value7()!!, r.value8(), r.value9())
		}
		val drift = dsl.select(MEMBER_DB_DRIFT.PERSON_ID, PERSON.FIRST_NAME, PERSON.LAST_NAME, PERSON.PREFERRED_NAME, MEMBER_DB_DRIFT.FIELD,
			MEMBER_DB_DRIFT.PORTAL_VALUE, MEMBER_DB_DRIFT.MEMBER_DB_VALUE, MEMBER_DB_DRIFT.FIRST_SEEN_AT)
			.from(MEMBER_DB_DRIFT).join(PERSON).on(PERSON.ID.eq(MEMBER_DB_DRIFT.PERSON_ID)).orderBy(MEMBER_DB_DRIFT.FIRST_SEEN_AT).limit(500)
			.fetch { MemberDbDriftRow(it.value1()!!, name(it.value2(), it.value3(), it.value4()), it.value5()!!, it.value6(), it.value7(), it.value8()!!) }
		return MemberDbStatus(
			memberDb.configured, properties.write, properties.pull,
			state?.dryRun ?: true, state?.paused ?: false, state?.pauseReason,
			state?.lastPullAt, state?.lastPullStatus, state?.lastPullError,
			rows.filter { it.value5() == "pending" }.map(toRow), rows.filter { it.value5() == "failed" }.map(toRow), drift,
			projectsEnabled = state?.projectsEnabled ?: false,
			projectWrites = dsl.select(MEMBER_DB_PROJECT_WRITE.PROJECT_ID, PROJECT.NAME, MEMBER_DB_PROJECT_WRITE.STATE, MEMBER_DB_PROJECT_WRITE.REQUESTED_AT,
				MEMBER_DB_PROJECT_WRITE.ATTEMPTS, MEMBER_DB_PROJECT_WRITE.NEXT_TRY_AT, MEMBER_DB_PROJECT_WRITE.LAST_ERROR, MEMBER_DB_PROJECT_WRITE.WAITING_ON)
				.from(MEMBER_DB_PROJECT_WRITE).join(PROJECT).on(PROJECT.ID.eq(MEMBER_DB_PROJECT_WRITE.PROJECT_ID))
				.where(MEMBER_DB_PROJECT_WRITE.STATE.`in`("pending", "failed")).orderBy(MEMBER_DB_PROJECT_WRITE.REQUESTED_AT).limit(500)
				.fetch { MemberDbQueueRow(it.value1()!!, it.value2()!!, it.value3()!!, it.value4()!!, it.value5()!!, it.value6(), it.value7(), waitingOn(it.value8())) },
			leadershipWrites = dsl.select(MEMBER_DB_LEADERSHIP_WRITE.CHAPTER_ROLE_ID, PERSON.FIRST_NAME, PERSON.LAST_NAME, PERSON.PREFERRED_NAME, MEMBER_DB_LEADERSHIP_WRITE.STATE,
				MEMBER_DB_LEADERSHIP_WRITE.REQUESTED_AT, MEMBER_DB_LEADERSHIP_WRITE.ATTEMPTS, MEMBER_DB_LEADERSHIP_WRITE.NEXT_TRY_AT, MEMBER_DB_LEADERSHIP_WRITE.LAST_ERROR,
				MEMBER_DB_LEADERSHIP_WRITE.WAITING_ON)
				.from(MEMBER_DB_LEADERSHIP_WRITE).join(CHAPTER_ROLE).on(CHAPTER_ROLE.ID.eq(MEMBER_DB_LEADERSHIP_WRITE.CHAPTER_ROLE_ID))
				.join(PERSON).on(PERSON.ID.eq(CHAPTER_ROLE.PERSON_ID))
				.where(MEMBER_DB_LEADERSHIP_WRITE.STATE.`in`("pending", "failed")).orderBy(MEMBER_DB_LEADERSHIP_WRITE.REQUESTED_AT).limit(500)
				.fetch {
					MemberDbQueueRow(it.value1()!!, name(it.value2(), it.value3(), it.value4()), it.value5()!!, it.value6()!!, it.value7()!!, it.value8(), it.value9(), waitingOn(it.value10()))
				},
		)
	}

	private fun audit(viewer: Viewer, action: String, after: Map<String, Any?>) {
		dsl.insertInto(AUDIT_EVENT)
			.set(AUDIT_EVENT.ACTOR_TYPE, if (viewer.personId != null) "person" else "system").set(AUDIT_EVENT.ACTOR_PERSON_ID, viewer.personId)
			.set(AUDIT_EVENT.ACTION, action).set(AUDIT_EVENT.TARGET_TYPE, "member_db").set(AUDIT_EVENT.AFTER, JSONB.valueOf(json.writeValueAsString(after)))
			.execute()
	}
}
