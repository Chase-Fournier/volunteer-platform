package org.hack4impact.portal.adapters.google

import com.google.auth.oauth2.ServiceAccountCredentials

class GoogleServiceAccountToken(keyJson: String, subject: String, scopes: List<String>) : () -> String {
	private val credentials = ServiceAccountCredentials.fromStream(keyJson.byteInputStream()).createScoped(scopes).createDelegated(subject)

	@Synchronized
	override fun invoke(): String {
		credentials.refreshIfExpired()
		return checkNotNull(credentials.accessToken) { "Google returned no access token" }.tokenValue
	}

	companion object {
		val READ_SCOPES = listOf(
			"https://www.googleapis.com/auth/admin.directory.user.readonly",
			"https://www.googleapis.com/auth/admin.directory.group.readonly",
			"https://www.googleapis.com/auth/admin.directory.group.member.readonly",
		)

		val WRITE_SCOPES = listOf("https://www.googleapis.com/auth/admin.directory.group")

		val USER_SCOPES = listOf("https://www.googleapis.com/auth/admin.directory.user")
	}
}
