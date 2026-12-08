package org.hack4impact.portal.agreements

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.annotation.Configuration
import org.springframework.modulith.events.ApplicationModuleListener
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class AgreementsRequested(val projectId: UUID)

@Component
class AgreementRequests(private val events: ApplicationEventPublisher) {
	@Transactional
	fun request(projectId: UUID) = events.publishEvent(AgreementsRequested(projectId))
}

@Component
class AgreementListener(private val agreements: AgreementService, @Value("\${portal.agreements.on-request:true}") private val enabled: Boolean) {
	@ApplicationModuleListener(propagation = org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
	fun on(event: AgreementsRequested) {
		if (enabled) agreements.sendProjectAgreements(event.projectId)
	}
}

@Configuration(proxyBeanMethods = false)
class AgreementSchedule(private val agreements: AgreementService, @Value("\${portal.agreements.schedule-enabled:true}") private val enabled: Boolean) {
	private val log = LoggerFactory.getLogger(javaClass)

	@Scheduled(fixedDelayString = "\${portal.agreements.pass-every:PT5M}", initialDelayString = "PT1M")
	fun pass() {
		if (!enabled) return
		val report = agreements.pass()
		if (report != AgreementService.PassReport()) log.info("Agreements: {}", report)
	}
}
