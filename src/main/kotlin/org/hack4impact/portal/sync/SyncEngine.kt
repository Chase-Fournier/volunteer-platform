package org.hack4impact.portal.sync

import org.hack4impact.portal.adapters.AccountState
import org.hack4impact.portal.adapters.AdapterException
import org.hack4impact.portal.adapters.NotFound
import org.hack4impact.portal.adapters.ReadAdapter
import org.hack4impact.portal.adapters.ToolAccount
import org.hack4impact.portal.adapters.WriteAdapter
import org.hack4impact.portal.national.AdminQueue
import org.hack4impact.portal.db.tables.references.AUDIT_EVENT
import org.hack4impact.portal.db.tables.references.CHAPTER_RESOURCE
import org.hack4impact.portal.db.tables.references.PERSON
import org.hack4impact.portal.db.tables.references.PROJECT
import org.hack4impact.portal.db.tables.references.PROJECT_MEMBER
import org.hack4impact.portal.db.tables.references.PROJECT_RESOURCE
import org.hack4impact.portal.db.tables.references.RESOURCE
import org.hack4impact.portal.db.tables.references.SYNC_CHANGE
import org.hack4impact.portal.db.tables.references.SYNC_RECORD
import org.hack4impact.portal.db.tables.references.SYNC_RUN
import org.hack4impact.portal.db.tables.references.TOOL_ACCOUNT
import org.hack4impact.portal.db.tables.references.TOOL_SETTING
import org.hack4impact.portal.resolver.Access
import org.hack4impact.portal.resolver.Membership
import org.hack4impact.portal.resolver.Plan
import org.hack4impact.portal.resolver.Planner
import org.hack4impact.portal.resolver.Reason
import org.hack4impact.portal.resolver.Resolution
import org.hack4impact.portal.resolver.Resolver
import org.hack4impact.portal.resolver.Tool
import org.jooq.DSLContext
import org.jooq.JSONB
import org.jooq.impl.DSL
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper
import java.time.OffsetDateTime
import java.util.UUID

data class ToolRunReport(
	val tool: Tool,
	val runId: UUID?,
	val status: String,
	val adds: Int = 0,
	val changes: Int = 0,
	val removals: Int = 0,
	val drift: Int = 0,
	val unmatchedAccounts: Int = 0,
	val missingResources: Int = 0,
	val creates: Int = 0,
	val wouldPause: String? = null,
	val error: String? = null,
	val applied: Int = 0,
	val removed: Int = 0,
	val confirmed: Int = 0,
	val archives: Int = 0,
)

@Component
class SyncEngine(
	private val dsl: DSLContext,
	private val worlds: WorldLoader,
	private val adapters: List<ReadAdapter>,
	private val writers: List<WriteAdapter>,
	private val applier: SyncApplier,
	private val queue: AdminQueue,
	private val existing: ExistingResources,
	private val scope: SyncScope,
	private val transactions: TransactionTemplate,
	private val locks: RunLocks,
	private val tools: org.hack4impact.portal.tools.ToolRegistry,
) {
	private val log = LoggerFactory.getLogger(javaClass)
	private val json = JsonMapper.builder().build()

	private data class ManagedResource(val id: UUID, val externalId: String)

	internal data class Actual(
		val memberships: List<Membership>,
		val unmatched: List<Pair<UUID, String>>,
		val missing: List<UUID>,
		val toCreate: List<UUID>,
		val memberAccounts: Map<Pair<UUID, UUID>, String> = emptyMap(),
		val people: Map<UUID, ToolAccount> = emptyMap(),
		val toArchive: List<UUID> = emptyList(),
		val implicit: Set<Pair<UUID, UUID>> = emptySet(),
		val existing: List<UUID> = emptyList(),
		val untouched: Set<UUID> = emptySet(),
	)


	fun run(trigger: String, tools: Set<Tool>? = null): List<ToolRunReport> = sync(trigger, tools, forceDryRun = false)

	fun dryRun(trigger: String, tools: Set<Tool>? = null): List<ToolRunReport> = sync(trigger, tools, forceDryRun = true)

	private fun sync(trigger: String, tools: Set<Tool>?, forceDryRun: Boolean): List<ToolRunReport> =
		locks.exclusive(RunLocks.SYNC) { syncNow(trigger, tools, forceDryRun) }

	private fun syncNow(trigger: String, tools: Set<Tool>?, forceDryRun: Boolean): List<ToolRunReport> {
		val loaded = worlds.load()
		loaded.warnings.forEach { log.warn("Sync: {}", it) }
		val resolution = Resolver.resolve(loaded.world)
		val resourceTool = loaded.world.resources.associate { it.id to it.tool }
		val reports = adapters
			.filter { tools == null || it.tool in tools }
			.sortedBy { it.tool }
			.map { adapter -> runTool(adapter, trigger, resolution, resourceTool, forceDryRun) }
		return reports
	}

	private fun runTool(adapter: ReadAdapter, trigger: String, resolution: Resolution, resourceTool: Map<UUID, Tool>, forceDryRun: Boolean): ToolRunReport {
		val tool = adapter.tool
		val setting = dsl.selectFrom(TOOL_SETTING).where(TOOL_SETTING.TOOL.eq(tool.name.lowercase())).fetchOne()
		if (setting?.enabled == false) {
			val runId = recordRun(tool, trigger, "paused", null, "paused by the kill switch${setting.pauseReason?.let { ": $it" } ?: ""}")
			return ToolRunReport(tool, runId, "paused", error = "paused by the kill switch")
		}
		val actual = try {
			readActual(adapter)
		} catch (e: AdapterException) {
			val runId = recordRun(tool, trigger, "failed", null, e.message)
			return ToolRunReport(tool, runId, "failed", error = e.message)
		}

		val ofTool = { id: UUID -> resourceTool[id] == tool }
		val missing = actual.missing.toSet()
		queue.resourcesMissing(tool, missing)
		val desired = Resolution(
			resolution.grants.filter { ofTool(it.resourceId) && (it.personId to it.resourceId) !in actual.implicit && it.resourceId !in actual.untouched && it.resourceId !in missing },
			resolution.withheld.filter { ofTool(it.resourceId) },
		)
		val records = dsl.select(SYNC_RECORD.PERSON_ID, SYNC_RECORD.RESOURCE_ID, SYNC_RECORD.REASONS, SYNC_RECORD.APPLIED_ACCESS_LEVEL).from(SYNC_RECORD)
			.where(SYNC_RECORD.APPLIED_AT.isNotNull)
			.fetch()
			.filter { ofTool(it.value2()!!) }
		val previous = records.associate { (it.value1()!! to it.value2()!!) to reasonsFrom(it.value3()) }
		val applied = records.mapNotNull { r -> r.value4()?.let { level -> (r.value1()!! to r.value2()!!) to Access.valueOf(level.uppercase()) } }.toMap()
		val plan = Planner.plan(desired, actual.memberships, previous, applied)
		val deliberate = deliberate(plan)
		val wouldPause = blastRadius(plan, actual.memberships, setting?.maxRemovals ?: 25, setting?.maxRemovalRatio?.toDouble() ?: 0.2, deliberate)

		val writer = writers.firstOrNull { it.tool == tool }
		if (!forceDryRun && setting?.dryRun == false && writer != null) {
			val taken = plan.removals.map { it.personId to it.resourceId }.filter { it !in deliberate } + plan.lowerings.map { it.grant.personId to it.grant.resourceId }
			val hold = wouldPause?.takeUnless { queue.removalsConfirmed(tool, taken) }
			return applier.apply(tool, trigger, writer, plan, actual, desired, hold, deliberate)
		}
		val runId = transactions.execute { record(tool, trigger, plan, actual, desired, wouldPause) }
		return ToolRunReport(
			tool, runId, if (wouldPause == null) "completed" else "paused",
			plan.adds.size, plan.changes.size, plan.removals.size, plan.drift.size, actual.unmatched.size, actual.missing.size, actual.toCreate.size, wouldPause,
			archives = actual.toArchive.size,
		)
	}

	private fun readActual(adapter: ReadAdapter): Actual {
		val accounts = adapter.accounts()
		val accountsById = accounts.filter { it.externalId != null }.associateBy { it.externalId!! }
		val matcher = AccountMatcher.load(dsl, adapter.tool)
		val matched = accounts.mapNotNull { a -> a.externalId?.let { id -> matcher.match(id, a.login, a.email)?.let { it.personId to a } } }.groupBy({ it.first }, { it.second })
		val orgEmails = dsl.select(PERSON.ID, PERSON.ORG_EMAIL).from(PERSON).where(PERSON.ID.`in`(matched.filterValues { it.size > 1 }.keys))
			.fetch().associate { it.value1()!! to it.value2() }
		val people = matched.mapValues { (_, options) -> options.filter { it.state != AccountState.SUSPENDED } }.filterValues { it.isNotEmpty() }
			.mapValues { (person, options) -> options.firstOrNull { o -> orgEmails[person]?.let { o.email.equals(it, ignoreCase = true) } == true } ?: options.first() }
		val tool = adapter.tool.name.lowercase()
		val managed = dsl.select(RESOURCE.ID, RESOURCE.EXTERNAL_ID).from(RESOURCE)
			.where(RESOURCE.TOOL.eq(tool), RESOURCE.EXTERNAL_ID.isNotNull, RESOURCE.ARCHIVED_AT.isNull, RESOURCE.MANAGED.ne("unmanaged"))
			.fetch { ManagedResource(it.value1()!!, it.value2()!!) }
		val memberships = mutableListOf<Membership>()
		val memberAccounts = mutableMapOf<Pair<UUID, UUID>, String>()
		val implicit = mutableSetOf<Pair<UUID, UUID>>()
		val unmatched = mutableListOf<Pair<UUID, String>>()
		val missing = mutableListOf<UUID>()
		for (resource in managed) {
			val members = try {
				adapter.members(resource.externalId)
			} catch (e: NotFound) {
				missing += resource.id
				continue
			}
			for (member in members) {
				val account = accountsById[member.accountId]
				val person = matcher.match(member.accountId, member.login ?: account?.login, account?.email)?.personId
				if (member.implicit) {
					person?.let { implicit += it to resource.id }
				} else if (person == null) {
					unmatched += resource.id to member.accountId
				} else {
					memberships += Membership(person, resource.id, member.access)
					memberAccounts[person to resource.id] = member.accountId
				}
			}
		}
		val wanted = dsl.select(RESOURCE.ID, RESOURCE.NAME).from(RESOURCE)
			.where(
				RESOURCE.TOOL.eq(tool), RESOURCE.EXTERNAL_ID.isNull, RESOURCE.ARCHIVED_AT.isNull, RESOURCE.MANAGED.eq("portal"), RESOURCE.EXISTS_IN_TOOL_AT.isNull,
				DSL.exists(DSL.selectOne().from(PROJECT_RESOURCE).join(PROJECT).on(PROJECT.ID.eq(PROJECT_RESOURCE.PROJECT_ID))
					.where(PROJECT_RESOURCE.RESOURCE_ID.eq(RESOURCE.ID), PROJECT.STATUS.`in`("active", "paused")))
					.or(DSL.exists(DSL.selectOne().from(CHAPTER_RESOURCE).where(CHAPTER_RESOURCE.RESOURCE_ID.eq(RESOURCE.ID)))),
			)
			.fetch { it.value1()!! to it.value2()!! }
		val listing = if (wanted.isEmpty()) emptyList() else adapter.resources()
		val existingNow = wanted.mapNotNull { (id, name) -> ExistingResources.find(adapter.tool, name, listing)?.let { id to it } }
		existingNow.forEach { (id, found) -> existing.record(adapter.tool, id, wanted.first { it.first == id }.second, found.externalId) }
		val toCreate = wanted.map { it.first } - existingNow.map { it.first }.toSet()
		val untouched = scope.untouched(tool)
		val toArchive = if (!tools[adapter.tool].archiveOnClose) emptyList() else dsl.select(RESOURCE.ID).from(RESOURCE)
			.where(
				RESOURCE.TOOL.eq(tool), RESOURCE.EXTERNAL_ID.isNotNull, RESOURCE.ARCHIVED_AT.isNull, RESOURCE.MANAGED.eq("portal"),
				DSL.exists(DSL.selectOne().from(PROJECT_RESOURCE).where(PROJECT_RESOURCE.RESOURCE_ID.eq(RESOURCE.ID))),
				DSL.notExists(DSL.selectOne().from(PROJECT_RESOURCE).join(PROJECT).on(PROJECT.ID.eq(PROJECT_RESOURCE.PROJECT_ID))
					.where(PROJECT_RESOURCE.RESOURCE_ID.eq(RESOURCE.ID), PROJECT.STATUS.ne("closed"))),
				DSL.notExists(DSL.selectOne().from(CHAPTER_RESOURCE).where(CHAPTER_RESOURCE.RESOURCE_ID.eq(RESOURCE.ID))),
			)
			.fetch(RESOURCE.ID).filterNotNull()
		return Actual(memberships, unmatched, missing, toCreate, memberAccounts, people, toArchive, implicit, existingNow.map { it.first }, untouched)
	}

	private fun deliberate(plan: Plan): Set<Pair<UUID, UUID>> {
		val candidates = plan.removals.filter { r -> r.previousReasons.isNotEmpty() && r.previousReasons.all { it is Reason.ProjectMember } }
		if (candidates.isEmpty()) return emptySet()
		val projects = candidates.flatMap { r -> r.previousReasons.map { (it as Reason.ProjectMember).projectId } }.toSet()
		val closed = dsl.select(PROJECT.ID).from(PROJECT).where(PROJECT.ID.`in`(projects), PROJECT.STATUS.eq("closed")).fetch(PROJECT.ID).toSet()
		val onTeam = dsl.select(PROJECT_MEMBER.PROJECT_ID, PROJECT_MEMBER.PERSON_ID).from(PROJECT_MEMBER)
			.where(PROJECT_MEMBER.PROJECT_ID.`in`(projects), PROJECT_MEMBER.REMOVED_AT.isNull).fetch { it.value1() to it.value2() }.toSet()
		return candidates
			.filter { r -> r.previousReasons.all { val p = (it as Reason.ProjectMember).projectId; p in closed || (p to r.personId) !in onTeam } }
			.map { it.personId to it.resourceId }.toSet()
	}

	private fun blastRadius(plan: Plan, actual: List<Membership>, maxRemovals: Int, maxRatio: Double, deliberate: Set<Pair<UUID, UUID>>): String? {
		val taken = plan.removals.filter { (it.personId to it.resourceId) !in deliberate }.map { it.resourceId } + plan.lowerings.map { it.grant.resourceId }
		if (taken.size > maxRemovals) return "${taken.size} removals is over the limit of $maxRemovals"
		val membersPerResource = actual.groupingBy { it.resourceId }.eachCount()
		return taken.groupingBy { it }.eachCount().entries.firstNotNullOfOrNull { (resource, removed) ->
			val total = membersPerResource[resource] ?: return@firstNotNullOfOrNull null
			if (total >= 5 && removed.toDouble() / total > maxRatio) "$removed of $total members of one resource would be removed (over ${(maxRatio * 100).toInt()}%)" else null
		}
	}

	private fun record(tool: Tool, trigger: String, plan: Plan, actual: Actual, desired: Resolution, wouldPause: String?): UUID {
		val runId = recordRun(tool, trigger, if (wouldPause == null) "completed" else "paused", plan, wouldPause)
		fun change(kind: String, person: UUID?, resource: UUID?, account: String? = null, from: Access? = null, to: Access? = null, reasons: List<Reason> = emptyList()) =
			dsl.insertInto(SYNC_CHANGE)
				.set(SYNC_CHANGE.RUN_ID, runId).set(SYNC_CHANGE.KIND, kind).set(SYNC_CHANGE.PERSON_ID, person).set(SYNC_CHANGE.RESOURCE_ID, resource)
				.set(SYNC_CHANGE.ACCOUNT_ID, account).set(SYNC_CHANGE.FROM_ACCESS, from?.name?.lowercase()).set(SYNC_CHANGE.TO_ACCESS, to?.name?.lowercase())
				.set(SYNC_CHANGE.REASONS, reasonsJson(reasons))
		val queries = buildList {
			plan.adds.forEach { add(change("add", it.personId, it.resourceId, to = it.access, reasons = it.reasons)) }
			plan.changes.forEach { add(change("change", it.grant.personId, it.grant.resourceId, from = it.from, to = it.grant.access, reasons = it.grant.reasons)) }
			plan.removals.forEach { add(change("remove", it.personId, it.resourceId, from = it.access, reasons = it.previousReasons)) }
			plan.drift.forEach { add(change("drift", it.personId, it.resourceId, from = it.access)) }
			actual.unmatched.forEach { (resource, account) -> add(change("unmatched_account", null, resource, account = account)) }
			actual.missing.forEach { add(change("missing_resource", null, it)) }
			actual.toCreate.forEach { add(change("create_resource", null, it)) }
			actual.toArchive.forEach { add(change("archive_resource", null, it)) }
			actual.existing.forEach { add(change("resource_exists", null, it)) }
		}
		dsl.batch(queries).execute()

		val have = actual.memberships.associateBy { it.personId to it.resourceId }
		val now = OffsetDateTime.now()
		desired.grants.forEach { grant ->
			val current = have[grant.personId to grant.resourceId]
			val inSync = current?.access == grant.access
			dsl.insertInto(SYNC_RECORD)
				.set(SYNC_RECORD.PERSON_ID, grant.personId).set(SYNC_RECORD.RESOURCE_ID, grant.resourceId)
				.set(SYNC_RECORD.DESIRED, "present").set(SYNC_RECORD.DESIRED_ACCESS_LEVEL, grant.access.name.lowercase())
				.set(SYNC_RECORD.REASONS, reasonsJson(grant.reasons))
				.set(SYNC_RECORD.ACTUAL, if (current == null) "absent" else "present")
				.set(SYNC_RECORD.STATUS, if (inSync) "in_sync" else "pending")
				.set(SYNC_RECORD.LAST_ATTEMPT_AT, now).set(SYNC_RECORD.LAST_RUN_ID, runId)
				.onConflict(SYNC_RECORD.PERSON_ID, SYNC_RECORD.RESOURCE_ID).doUpdate()
				.set(SYNC_RECORD.DESIRED, "present").set(SYNC_RECORD.DESIRED_ACCESS_LEVEL, grant.access.name.lowercase())
				.set(SYNC_RECORD.REASONS, reasonsJson(grant.reasons))
				.set(SYNC_RECORD.ACTUAL, if (current == null) "absent" else "present")
				.set(SYNC_RECORD.STATUS, if (inSync) DSL.inline("in_sync") else DSL.case_()
					.`when`(SYNC_RECORD.STATUS.`in`("dead_letter", "waiting_on_member", "manual_task", "failed"), SYNC_RECORD.STATUS).else_(DSL.inline("pending")))
				.set(SYNC_RECORD.LAST_ATTEMPT_AT, now).set(SYNC_RECORD.LAST_RUN_ID, runId)
				.execute()
		}
		dsl.insertInto(AUDIT_EVENT)
			.set(AUDIT_EVENT.ACTOR_TYPE, "sync").set(AUDIT_EVENT.ACTION, "sync.dry_run")
			.set(AUDIT_EVENT.TARGET_TYPE, "sync_run").set(AUDIT_EVENT.TARGET_ID, runId)
			.set(AUDIT_EVENT.AFTER, JSONB.valueOf("""{"tool":"${tool.name.lowercase()}","adds":${plan.adds.size},"changes":${plan.changes.size},"removals":${plan.removals.size},"drift":${plan.drift.size}}"""))
			.execute()
		return runId
	}

	private fun recordRun(tool: Tool, trigger: String, status: String, plan: Plan?, error: String?): UUID =
		dsl.insertInto(SYNC_RUN)
			.set(SYNC_RUN.TOOL, tool.name.lowercase()).set(SYNC_RUN.MODE, "dry_run").set(SYNC_RUN.TRIGGER, trigger).set(SYNC_RUN.STATUS, status)
			.set(SYNC_RUN.FINISHED_AT, OffsetDateTime.now())
			.set(SYNC_RUN.PLANNED_ADDS, (plan?.adds?.size ?: 0) + (plan?.changes?.size ?: 0))
			.set(SYNC_RUN.PLANNED_REMOVES, plan?.removals?.size ?: 0)
			.set(SYNC_RUN.ERROR, error)
			.returningResult(SYNC_RUN.ID).fetchSingle().value1()!!

	internal fun reasonsJson(reasons: List<Reason>): JSONB = JSONB.valueOf(json.writeValueAsString(reasons.map(::reasonMap)))

	private fun reasonMap(reason: Reason): Map<String, String> = when (reason) {
		is Reason.ChapterMember -> mapOf("type" to "chapter_member", "chapterId" to reason.chapterId.toString())
		is Reason.ChapterLead -> mapOf("type" to "chapter_lead", "chapterId" to reason.chapterId.toString())
		is Reason.ProjectMember -> mapOf("type" to "project_member", "projectId" to reason.projectId.toString())
		is Reason.FromRule -> mapOf("type" to "rule", "ruleId" to reason.ruleId.toString())
		is Reason.NationalDefault -> mapOf("type" to "national_default", "ruleId" to reason.ruleId.toString())
	}

	private fun reasonsFrom(value: JSONB?): List<Reason> {
		if (value == null) return emptyList()
		return buildList {
			json.readTree(value.data()).forEach { r ->
				val id = { field: String -> UUID.fromString(r.path(field).asString()) }
				when (r.path("type").asString()) {
					"chapter_member" -> add(Reason.ChapterMember(id("chapterId")))
					"chapter_lead" -> add(Reason.ChapterLead(id("chapterId")))
					"project_member" -> add(Reason.ProjectMember(id("projectId")))
					"rule" -> add(Reason.FromRule(id("ruleId")))
					"national_default" -> add(Reason.NationalDefault(id("ruleId")))
				}
			}
		}
	}
}
