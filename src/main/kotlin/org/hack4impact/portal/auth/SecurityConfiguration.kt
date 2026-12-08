package org.hack4impact.portal.auth

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.HttpStatusEntryPoint
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher

@ConfigurationProperties("portal.auth")
data class AuthProperties(val allowedDomain: String = "hack4impact.org")

@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
@EnableConfigurationProperties(AuthProperties::class)
class SecurityConfiguration {
	private val log = org.slf4j.LoggerFactory.getLogger(javaClass)


	@Bean
	fun portalSecurity(
		http: HttpSecurity,
		clients: ClientRegistrationRepository,
		users: OAuth2UserService<OidcUserRequest, OidcUser>,
		properties: AuthProperties,
		@Value("\${portal.frontend-url}") frontendUrl: String,
	): SecurityFilterChain {
		val api = PathPatternRequestMatcher.withDefaults().matcher("/api/**")
		val frontend = frontendUrl.trimEnd('/')
		http
			.authorizeHttpRequests {
				it.requestMatchers("/api/status", "/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
				it.requestMatchers("/api/webhooks/**").permitAll()
				it.requestMatchers("/api/**", "/v3/api-docs", "/v3/api-docs/**").authenticated()
				it.requestMatchers("/scalar", "/scalar/**").permitAll()
				it.anyRequest().permitAll()
			}
			.oauth2Login {
				it.authorizationEndpoint { endpoint -> endpoint.authorizationRequestResolver(workspaceHint(clients)) }
				it.userInfoEndpoint { info -> info.oidcUserService(users) }
				it.defaultSuccessUrl("$frontend/", true)
				it.failureUrl("$frontend/?signin=denied")
			}
			.logout { it.logoutSuccessUrl("$frontend/") }
			.exceptionHandling { it.defaultAuthenticationEntryPointFor(HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), api) }
			.csrf {
				it.spa()
				it.ignoringRequestMatchers("/api/webhooks/**")
			}
		return http.build()
	}

	@Bean
	fun portalUsers(properties: AuthProperties, viewers: Viewers): OAuth2UserService<OidcUserRequest, OidcUser> {
		val google = OidcUserService()
		return OAuth2UserService { request ->
			val user = google.loadUser(request)
			DomainCheck.rejection(user.claims, properties.allowedDomain)?.let { throw OAuth2AuthenticationException(OAuth2Error("domain_not_allowed", it, null)) }
			viewers.linkGoogleAccount(user)
			val email = user.email
			if (email.isNullOrBlank()) log.warn("Sign-in without an email claim (claims: {})", user.claims.keys.sorted())
			else log.info("Sign-in: {} ({})", email, if (viewers.of(user).personId != null) "member" else "not linked to a member")
			user
		}
	}

	private fun workspaceHint(clients: ClientRegistrationRepository) =
		DefaultOAuth2AuthorizationRequestResolver(clients, "/oauth2/authorization").apply {
			setAuthorizationRequestCustomizer { it.additionalParameters { params -> params["hd"] = "*" } }
		}
}

object DomainCheck {
	fun rejection(claims: Map<String, Any?>, allowedDomain: String): String? {
		val email = (claims["email"] as? String)?.lowercase()
		val allowed = allowedDomain.lowercase()
		return when {
			email == null -> "no email in the Google account"
			claims["email_verified"] != true -> "email not verified"
			!within((claims["hd"] as? String)?.lowercase(), allowed) -> "not a $allowedDomain account"
			!within(email.substringAfterLast('@'), allowed) -> "not a $allowedDomain address"
			else -> null
		}
	}

	private fun within(domain: String?, allowed: String) = domain != null && (domain == allowed || domain.endsWith(".$allowed"))
}
