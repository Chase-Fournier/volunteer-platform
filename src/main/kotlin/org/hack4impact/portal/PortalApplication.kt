package org.hack4impact.portal

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.context.properties.ConfigurationPropertiesScan
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.boot.runApplication
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

@SpringBootApplication
@ConfigurationPropertiesScan
class PortalApplication

@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = ["portal.scheduling.enabled"], matchIfMissing = true)
@EnableScheduling
class Scheduling

fun main(args: Array<String>) {
	runApplication<PortalApplication>(*args)
}
