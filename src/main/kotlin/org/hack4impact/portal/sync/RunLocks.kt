package org.hack4impact.portal.sync

import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import javax.sql.DataSource

@Component
class RunLocks(private val dataSource: DataSource) {
	companion object {
		const val SYNC = 7_244_501L
		const val AGREEMENTS = 7_244_502L
	}

	private val locks = ConcurrentHashMap<Long, ReentrantLock>()

	fun <T> exclusive(key: Long, block: () -> T): T {
		val lock = locks.computeIfAbsent(key) { ReentrantLock() }
		lock.lock()
		try {
			dataSource.connection.use { connection ->
				connection.prepareStatement("SELECT pg_advisory_lock(?)").use { it.setLong(1, key); it.execute() }
				try {
					return block()
				} finally {
					connection.prepareStatement("SELECT pg_advisory_unlock(?)").use { it.setLong(1, key); it.execute() }
				}
			}
		} finally {
			lock.unlock()
		}
	}
}
