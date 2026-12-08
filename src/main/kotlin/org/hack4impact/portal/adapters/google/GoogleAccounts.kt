package org.hack4impact.portal.adapters.google

import org.hack4impact.portal.adapters.HttpJson
import org.hack4impact.portal.adapters.NotFound
import org.hack4impact.portal.adapters.Rejected
import org.hack4impact.portal.adapters.text
import org.hack4impact.portal.mail.NewAccount
import org.hack4impact.portal.resolver.Tool
import java.security.SecureRandom
import java.text.Normalizer

class GoogleAccounts(
	private val baseUrl: String,
	private val token: () -> String,
	orgUnitScope: String? = null,
	private val http: HttpJson = HttpJson(Tool.GOOGLE),
) {
	private val orgUnitScope = orgUnitScope?.takeIf { it.isNotBlank() }?.let(::orgUnitPath)
	private val users get() = "$baseUrl/admin/directory/v1/users"
	private val random = SecureRandom()

	fun create(firstName: String, lastName: String, domain: String, orgUnit: String, recoveryEmail: String?, taken: (String) -> Boolean = { false }): NewAccount =
		createAt(freeAddress(candidates(firstName, lastName), domain.lowercase(), taken), firstName, lastName, orgUnit, recoveryEmail)

	fun createAt(email: String, firstName: String, lastName: String, orgUnit: String, recoveryEmail: String?): NewAccount {
		val orgUnit = orgUnitPath(orgUnit)
		inScope(orgUnit)
		val password = (1..16).map { PASSWORD_CHARS[random.nextInt(PASSWORD_CHARS.length)] }.joinToString("")
		val body = buildMap {
			put("primaryEmail", email)
			put("name", mapOf("givenName" to firstName, "familyName" to lastName))
			put("password", password)
			put("changePasswordAtNextLogin", true)
			put("orgUnitPath", orgUnit)
			recoveryEmail?.let { put("recoveryEmail", it) }
		}
		val id = http.postJson(users, body, headers()).body.text("id")!!
		return NewAccount(id, email, password)
	}

	fun exists(email: String): Boolean = try { http.get("$users/${HttpJson.encode(email)}", headers()); true } catch (e: NotFound) { false }

	fun delete(userKey: String) {
		val user = try { http.get("$users/${HttpJson.encode(userKey)}", headers()).body } catch (e: NotFound) { return }
		inScope(user.text("orgUnitPath") ?: "/")
		http.delete("$users/${HttpJson.encode(userKey)}", headers())
	}

	fun accountsInScope(prefix: String): List<String> {
		val scope = orgUnitScope ?: return emptyList()
		val query = HttpJson.encode("orgUnitPath='$scope'")
		return http.get("$users?customer=my_customer&maxResults=500&query=$query", headers()).body.path("users").toList()
			.mapNotNull { it.text("primaryEmail") }.filter { it.startsWith(prefix) }
	}

	private fun freeAddress(locals: List<String>, domain: String, taken: (String) -> Boolean): String {
		for (local in locals) {
			val candidate = "$local@$domain"
			if (taken(candidate)) continue
			try {
				http.get("$users/${HttpJson.encode(candidate)}", headers())
			} catch (e: NotFound) {
				return candidate
			}
		}
		throw Rejected(Tool.GOOGLE, "no free address for ${locals.first()}@$domain")
	}

	private fun inScope(orgUnit: String) {
		if (orgUnitScope != null && orgUnit != orgUnitScope && !orgUnit.startsWith("$orgUnitScope/")) {
			throw Rejected(Tool.GOOGLE, "org unit $orgUnit is outside portal.adapters.google.user-scope")
		}
	}

	private fun headers() = mapOf("Authorization" to "Bearer ${token()}")

	companion object {
		private const val PASSWORD_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

		fun localPart(firstName: String): String = clean(firstName).ifEmpty { "member" }

		fun candidates(firstName: String, lastName: String): List<String> {
			val first = localPart(firstName)
			val last = clean(lastName)
			val dotted = if (last.isEmpty()) emptyList() else listOf("$first.$last", "${first.first()}.$last")
			return (listOf(first) + dotted + (2..99).map { "$first$it" }).distinct()
		}

		private fun clean(name: String) =
			Normalizer.normalize(name, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().filter { it in 'a'..'z' || it in '0'..'9' }

		fun orgUnitPath(value: String): String = "/" + value.trim().trim('/')
	}
}
