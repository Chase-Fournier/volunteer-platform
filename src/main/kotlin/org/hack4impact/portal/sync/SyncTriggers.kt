package org.hack4impact.portal.sync

import org.hack4impact.portal.resolver.Tool
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.boot.SpringApplication
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.ConfigurableApplicationContext
import org.springframework.context.annotation.Configuration
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import kotlin.system.exitProcess

data class SyncRequested(val trigger: String, val tools: Set<Tool>? = null)

object SyncTriggers {
	val ALL = setOf("schedule", "release", "manual", "agreement", "rule", "change", "recovery")
}

data class DryRunRequested(val trigger: String = "manual")

@Component
class SyncRequests(private val events: ApplicationEventPublisher) {
	@Transactional
	fun dryRun() = events.publishEvent(DryRunRequested())

	@Transactional
	fun request(trigger: String, tools: Set<Tool>? = null) {
		require(trigger in SyncTriggers.ALL) { "Unknown sync trigger $trigger" }
		events.publishEvent(SyncRequested(trigger, tools))
	}
}

@Component
class SyncListener(private val engine: SyncEngine, @org.springframework.beans.factory.annotation.Value("\${portal.sync.on-request:true}") private val enabled: Boolean) {
	private val log = LoggerFactory.getLogger(javaClass)

	private var running = false
	private var allTools = false
	private val tools = mutableSetOf<Tool>()
	private var trigger: String? = null

	@Volatile
	private var failed = false

	fun takeFailed(): Boolean = failed.also { failed = false }

	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	fun on(event: SyncRequested) {
		if (!enabled) return
		synchronized(this) {
			if (event.tools == null) allTools = true else tools += event.tools
			if (trigger == null) trigger = event.trigger
			if (running) return
			running = true
		}
		while (true) {
			val (which, these) = synchronized(this) {
				if (!allTools && tools.isEmpty()) {
					running = false
					return
				}
				val next = (trigger ?: "manual") to (if (allTools) null else tools.toSet())
				allTools = false
				tools.clear()
				trigger = null
				next
			}
			try {
				engine.run(which, these).forEach { log.info("Sync {} ({}): {}", it.tool, which, it) }
			} catch (e: RuntimeException) {
				log.error("Sync ({}) failed", which, e)
				failed = true
			}
		}
	}
}

@Component
class DryRunListener(private val engine: SyncEngine, @org.springframework.beans.factory.annotation.Value("\${portal.sync.on-request:true}") private val enabled: Boolean) {
	private val log = LoggerFactory.getLogger(javaClass)

	private var running = false
	private var again = false

	@ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
	fun on(event: DryRunRequested) {
		if (!enabled) return
		synchronized(this) {
			if (running) {
				again = true
				return
			}
			running = true
		}
		while (true) {
			try {
				engine.dryRun(event.trigger).forEach { log.info("Dry run {} ({}): {}", it.tool, event.trigger, it) }
			} catch (e: RuntimeException) {
				log.error("Dry run failed", e)
			}
			synchronized(this) {
				if (!again) {
					running = false
					return
				}
				again = false
			}
		}
	}
}

@Component
class SyncRetries(
	private val dsl: org.jooq.DSLContext,
	private val requests: SyncRequests,
	private val listener: SyncListener,
	@org.springframework.beans.factory.annotation.Value("\${portal.sync.waiting-every:PT1H}") private val waitingEvery: java.time.Duration,
) {
	private val log = LoggerFactory.getLogger(javaClass)

	@Scheduled(fixedDelayString = "\${portal.sync.retry-every:PT15M}", initialDelayString = "PT5M")
	fun pass() {
		if (listener.takeFailed()) {
			log.info("Retry pass: the last sync failed outright; syncing every tool")
			requests.request("schedule")
			return
		}
		val tools = due(java.time.OffsetDateTime.now())
		if (tools.isNotEmpty()) {
			log.info("Retry pass: syncing {} for unfinished changes", tools)
			requests.request("schedule", tools)
		}
	}

	fun due(now: java.time.OffsetDateTime): Set<Tool> {
		val record = org.hack4impact.portal.db.tables.references.SYNC_RECORD
		val resource = org.hack4impact.portal.db.tables.references.RESOURCE
		val setting = org.hack4impact.portal.db.tables.references.TOOL_SETTING
		val run = org.hack4impact.portal.db.tables.references.SYNC_RUN
		val live = dsl.select(setting.TOOL).from(setting).where(setting.ENABLED.isTrue, setting.DRY_RUN.isFalse).fetch().mapNotNull { it.value1() }.toSet()
		if (live.isEmpty()) return emptySet()
		val failed = dsl.selectDistinct(resource.TOOL).from(record).join(resource).on(resource.ID.eq(record.RESOURCE_ID))
			.where(record.STATUS.eq("failed"), record.NEXT_RETRY_AT.le(now), resource.ARCHIVED_AT.isNull).fetch().mapNotNull { it.value1() }
		val creating = dsl.selectDistinct(resource.TOOL).from(resource)
			.where(resource.EXTERNAL_ID.isNull, resource.ARCHIVED_AT.isNull, resource.CREATE_RETRY_AT.le(now)).fetch().mapNotNull { it.value1() }
		val lastRun = dsl.select(run.TOOL, org.jooq.impl.DSL.max(run.STARTED_AT)).from(run).where(run.MODE.eq("apply")).groupBy(run.TOOL).fetch()
			.associate { it.value1() to it.value2() }
		val waiting = dsl.selectDistinct(resource.TOOL).from(record).join(resource).on(resource.ID.eq(record.RESOURCE_ID))
			.where(record.STATUS.eq("waiting_on_member"), resource.ARCHIVED_AT.isNull).fetch().mapNotNull { it.value1() }
			.filter { tool -> lastRun[tool]?.isAfter(now.minus(waitingEvery)) != true }
		return (failed + creating + waiting).filter { it in live }.mapNotNull { Tool.fromKey(it) }.toSet()
	}
}

@Component
class SyncRecovery(
	private val dsl: org.jooq.DSLContext,
	private val locks: RunLocks,
	private val requests: SyncRequests,
	@org.springframework.beans.factory.annotation.Value("\${portal.sync.recovery:true}") private val enabled: Boolean,
) {
	private val log = LoggerFactory.getLogger(javaClass)

	@org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent::class)
	fun onStartup() {
		if (enabled) recover()
	}

	fun recover(): Int {
		val run = org.hack4impact.portal.db.tables.references.SYNC_RUN
		val interrupted = locks.exclusive(RunLocks.SYNC) {
			dsl.update(run).set(run.STATUS, "failed").set(run.ERROR, "The portal stopped during this run").set(run.FINISHED_AT, java.time.OffsetDateTime.now())
				.where(run.STATUS.eq("running")).execute()
		}
		if (interrupted > 0) {
			log.warn("{} sync runs were cut short when the portal stopped; syncing every tool once", interrupted)
			requests.request("recovery")
		}
		return interrupted
	}
}

@Configuration(proxyBeanMethods = false)
class SyncSchedule(private val requests: SyncRequests) {
	@Scheduled(cron = "\${portal.sync.cron:0 0 3 * * *}", zone = "America/New_York")
	fun nightly() = requests.request("schedule")
}

@Component
@ConditionalOnBooleanProperty("portal.sync.dry-run-once")
class SyncDryRunOnce(private val engine: SyncEngine, private val context: ConfigurableApplicationContext) : ApplicationRunner {
	override fun run(args: ApplicationArguments) {
		val reports = engine.dryRun("manual")
		val text = buildString {
			if (reports.isEmpty()) appendLine("No adapters enabled.")
			reports.forEach { r ->
				appendLine("== ${r.tool}: ${r.status}${r.error?.let { " ($it)" } ?: ""}")
				if (r.error == null) {
					appendLine("   add ${r.adds} · change ${r.changes} · remove ${r.removals} · drift ${r.drift} · unmatched accounts ${r.unmatchedAccounts} · missing resources ${r.missingResources} · create ${r.creates}")
					r.wouldPause?.let { appendLine("   a real run would pause: $it") }
					appendLine("   details: sync_change where run_id = ${r.runId}")
				}
			}
		}
		LoggerFactory.getLogger(javaClass).info("Dry run:\n{}", text)
		exitProcess(SpringApplication.exit(context, { if (reports.any { it.status == "failed" }) 1 else 0 }))
	}
}
