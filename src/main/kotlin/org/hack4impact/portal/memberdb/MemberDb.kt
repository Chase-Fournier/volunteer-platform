package org.hack4impact.portal.memberdb

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration

@ConfigurationProperties("portal.member-db")
data class MemberDbProperties(
	val url: String = "",
	val username: String = "",
	val password: String = "",
	val pull: Boolean = false,
	val pullInterval: Duration = Duration.ofMinutes(15),
	val write: Boolean = false,
	val connectTimeout: Duration = Duration.ofSeconds(10),
)

@Component
class MemberDb(private val properties: MemberDbProperties) : AutoCloseable {
	val configured get() = properties.url.isNotBlank()

	private val pool = lazy {
		check(configured) { "The member database isn't configured (MEMBER_DB_URL)" }
		HikariDataSource(
			HikariConfig().apply {
				jdbcUrl = properties.url
				username = properties.username
				password = properties.password
				maximumPoolSize = 2
				poolName = "member-db"
				connectionTimeout = properties.connectTimeout.toMillis()
			},
		)
	}

	private val dataSource by pool

	val jdbc: JdbcClient by lazy { JdbcClient.create(dataSource) }

	private val transactions by lazy { TransactionTemplate(DataSourceTransactionManager(dataSource)) }

	fun <T> inTransaction(block: (JdbcClient) -> T): T = transactions.execute { block(jdbc) }!!

	override fun close() {
		if (pool.isInitialized()) dataSource.close()
	}
}
