package org.hack4impact.portal.adapters

import org.hack4impact.portal.adapters.github.GitHubAppToken
import org.hack4impact.portal.adapters.github.GitHubReadAdapter
import org.hack4impact.portal.adapters.github.GitHubWriteAdapter
import org.hack4impact.portal.adapters.google.GoogleAccounts
import org.hack4impact.portal.adapters.google.GoogleReadAdapter
import org.hack4impact.portal.adapters.google.GoogleWriteAdapter
import org.hack4impact.portal.adapters.google.GoogleServiceAccountToken
import org.hack4impact.portal.adapters.slack.SlackReadAdapter
import org.hack4impact.portal.adapters.slack.SlackWriteAdapter
import org.hack4impact.portal.adapters.vaultwarden.VaultwardenApiKeyToken
import org.hack4impact.portal.adapters.vaultwarden.VaultwardenReadAdapter
import org.hack4impact.portal.adapters.vaultwarden.VaultwardenWriteAdapter
import org.hack4impact.portal.resolver.Tool
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.io.File
import java.net.http.HttpClient
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.time.Duration
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

@ConfigurationProperties("portal.adapters")
data class AdapterProperties(
	val github: GitHub = GitHub(),
	val slack: Slack = Slack(),
	val google: Google = Google(),
	val vaultwarden: Vaultwarden = Vaultwarden(),
	val documenso: Documenso = Documenso(),
) {
	data class GitHub(
		val enabled: Boolean = false,
		val baseUrl: String = "https://api.github.com",
		val org: String = "",
		val appId: String = "",
		val installationId: String = "",
		val privateKey: String = "",
		val write: Boolean = false,
	)

	data class Slack(val enabled: Boolean = false, val baseUrl: String = "https://slack.com/api", val botToken: String = "", val write: Boolean = false)

	data class Google(
		val enabled: Boolean = false,
		val baseUrl: String = "https://admin.googleapis.com",
		val adminSubject: String = "",
		val serviceAccountKey: String = "",
		val customer: String = "my_customer",
		val orgUnitPath: String = "",
		val groupScope: String = "",
		val write: Boolean = false,
		val createAccounts: Boolean = false,
		val userScope: String = "",
	)

	data class Documenso(
		val enabled: Boolean = false,
		val baseUrl: String = "",
		val token: String = "",
		val webhookSecret: String = "",
		val write: Boolean = false,
	)

	data class Vaultwarden(
		val enabled: Boolean = false,
		val baseUrl: String = "",
		val organizationId: String = "",
		val clientId: String = "",
		val clientSecret: String = "",
		val deviceId: String = "h4i-portal",
		val trustedCertificate: String = "",
		val write: Boolean = false,
		val masterPassword: String = "",
	)
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdapterProperties::class)
class AdapterConfiguration {
	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.google.create-accounts")
	fun googleAccounts(p: AdapterProperties): GoogleAccounts = with(p.google) {
		if (!enabled) error("portal.adapters.google.create-accounts needs portal.adapters.google.enabled")
		GoogleAccounts(
			baseUrl,
			GoogleServiceAccountToken(inlineOrFile(serviceAccountKey), required("google.admin-subject", adminSubject), GoogleServiceAccountToken.USER_SCOPES),
			orgUnitScope = userScope,
			http = HttpJson(Tool.GOOGLE),
		)
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.documenso.enabled")
	fun documensoClient(p: AdapterProperties) = with(p.documenso) {
		org.hack4impact.portal.adapters.documenso.DocumensoClient(required("documenso.base-url", baseUrl).trimEnd('/'), required("documenso.token", token))
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.slack.enabled")
	fun slackReadAdapter(p: AdapterProperties): ReadAdapter = with(p.slack) {
		val token = required("slack.bot-token", botToken)
		SlackReadAdapter(baseUrl, { token }, http = patient(Tool.SLACK))
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.slack.write")
	fun slackWriteAdapter(p: AdapterProperties): WriteAdapter = with(p.slack) {
		if (!enabled) error("portal.adapters.slack.write needs portal.adapters.slack.enabled")
		val token = required("slack.bot-token", botToken)
		SlackWriteAdapter(baseUrl, { token }, http = patient(Tool.SLACK))
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.google.enabled")
	fun googleReadAdapter(p: AdapterProperties): ReadAdapter = with(p.google) {
		GoogleReadAdapter(
			baseUrl, customer, orgUnitPath,
			GoogleServiceAccountToken(inlineOrFile(serviceAccountKey), required("google.admin-subject", adminSubject), GoogleServiceAccountToken.READ_SCOPES),
			groupScope = groupScope.takeIf { it.isNotBlank() }?.let { Regex(it, RegexOption.IGNORE_CASE) },
			http = patient(Tool.GOOGLE),
		)
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.google.write")
	fun googleWriteAdapter(p: AdapterProperties): WriteAdapter = with(p.google) {
		if (!enabled) error("portal.adapters.google.write needs portal.adapters.google.enabled")
		GoogleWriteAdapter(
			baseUrl,
			GoogleServiceAccountToken(inlineOrFile(serviceAccountKey), required("google.admin-subject", adminSubject), GoogleServiceAccountToken.WRITE_SCOPES),
			groupScope = groupScope.takeIf { it.isNotBlank() }?.let { Regex(it, RegexOption.IGNORE_CASE) },
			http = patient(Tool.GOOGLE),
		)
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.github.enabled")
	fun gitHubReadAdapter(p: AdapterProperties): ReadAdapter = with(p.github) {
		GitHubReadAdapter(baseUrl, githubOrg(required("github.org", org)), gitHubToken(this), http = patient(Tool.GITHUB))
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.github.write")
	fun gitHubWriteAdapter(p: AdapterProperties): WriteAdapter = with(p.github) {
		if (!enabled) error("portal.adapters.github.write needs portal.adapters.github.enabled")
		GitHubWriteAdapter(baseUrl, githubOrg(required("github.org", org)), gitHubToken(this), http = patient(Tool.GITHUB))
	}

	private fun gitHubToken(g: AdapterProperties.GitHub) =
		GitHubAppToken(g.baseUrl, required("github.app-id", g.appId), required("github.installation-id", g.installationId), inlineOrFile(g.privateKey))

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.vaultwarden.enabled")
	fun vaultwardenReadAdapter(p: AdapterProperties): ReadAdapter = with(p.vaultwarden) {
		val url = required("vaultwarden.base-url", baseUrl).trimEnd('/')
		val http = vaultwardenHttp(this)
		VaultwardenReadAdapter(url, required("vaultwarden.organization-id", organizationId), vaultwardenToken(this, url, http), http)
	}

	@Bean
	@ConditionalOnBooleanProperty("portal.adapters.vaultwarden.write")
	fun vaultwardenWriteAdapter(p: AdapterProperties): WriteAdapter = with(p.vaultwarden) {
		if (!enabled) error("portal.adapters.vaultwarden.write needs portal.adapters.vaultwarden.enabled")
		val url = required("vaultwarden.base-url", baseUrl).trimEnd('/')
		val http = vaultwardenHttp(this)
		VaultwardenWriteAdapter(
			url, required("vaultwarden.organization-id", organizationId), vaultwardenToken(this, url, http),
			required("vaultwarden.master-password", masterPassword), http,
		)
	}

	private fun vaultwardenToken(v: AdapterProperties.Vaultwarden, url: String, http: HttpJson) =
		VaultwardenApiKeyToken(url, required("vaultwarden.client-id", v.clientId), required("vaultwarden.client-secret", v.clientSecret), v.deviceId, http)

	private fun patient(tool: Tool) = HttpJson(tool, rateLimits = RateLimitPolicy.PATIENT)

	private fun required(name: String, value: String) = value.ifBlank { error("portal.adapters.$name must be set when the adapter is enabled") }

	private fun inlineOrFile(value: String): String {
		require(value.isNotBlank()) { "A key is required when the adapter is enabled" }
		val trimmed = value.trim()
		return if (trimmed.startsWith("-----") || trimmed.startsWith("{")) trimmed else File(trimmed).readText()
	}
}

internal fun githubOrg(value: String): String =
	value.trim().removePrefix("https://").removePrefix("http://").removePrefix("www.").removePrefix("github.com/").trim('/').substringBefore('/')

internal fun vaultwardenHttp(v: AdapterProperties.Vaultwarden): HttpJson =
	if (v.trustedCertificate.isBlank()) HttpJson(Tool.VAULTWARDEN, rateLimits = RateLimitPolicy.PATIENT)
	else HttpJson(Tool.VAULTWARDEN, client = trusting(v.trustedCertificate), rateLimits = RateLimitPolicy.PATIENT)

private fun trusting(pemPath: String): HttpClient {
	val certificate = File(pemPath).inputStream().use { CertificateFactory.getInstance("X.509").generateCertificate(it) }
	val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
		load(null)
		setCertificateEntry("trusted", certificate)
	}
	val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(store) }
	val tls = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
	return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).sslContext(tls).build()
}
