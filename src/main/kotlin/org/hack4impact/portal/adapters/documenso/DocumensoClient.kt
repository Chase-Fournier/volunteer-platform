package org.hack4impact.portal.adapters.documenso

import org.hack4impact.portal.adapters.HttpJson
import org.hack4impact.portal.adapters.Rejected
import org.hack4impact.portal.adapters.text
import org.hack4impact.portal.resolver.Tool
import java.util.concurrent.ConcurrentHashMap

class DocumensoClient(
	private val baseUrl: String,
	private val token: String,
	private val http: HttpJson = HttpJson(Tool.DOCUMENSO),
	private val quick: HttpJson = HttpJson(Tool.DOCUMENSO),
) {
	data class Signer(val recipientId: Int, val email: String, val signingUrl: String, val status: String, val rejectionReason: String?)

	data class Envelope(val id: String, val type: String, val status: String, val externalId: String?, val signers: List<Signer>, val items: List<String>, val completedAt: String?)

	private val api = "${baseUrl.trimEnd('/')}/api/v2"
	private val templateSigners = ConcurrentHashMap<String, Int>()

	fun templateSigner(templateId: String): Int = templateSigners.getOrPut(templateId) {
		val template = envelope(templateId)
		if (template.type != "TEMPLATE") throw Rejected(Tool.DOCUMENSO, "$templateId is a document, not a template: use the template's ID")
		template.signers.firstOrNull()?.recipientId ?: throw Rejected(Tool.DOCUMENSO, "template $templateId has no signer")
	}

	fun send(templateId: String, externalId: String, email: String, name: String, title: String, emailLink: Boolean, redirectUrl: String?): Envelope {
		val payload = mapOf(
			"envelopeId" to templateId,
			"externalId" to externalId,
			"recipients" to listOf(mapOf("id" to templateSigner(templateId), "email" to email, "name" to name)),
			"distributeDocument" to true,
			"override" to buildMap {
				put("title", title)
				put("distributionMethod", if (emailLink) "EMAIL" else "NONE")
				redirectUrl?.let { put("redirectUrl", it) }
			},
		)
		val created = http.postMultipart("$api/envelope/use", mapOf("payload" to HttpJson.MAPPER.writeValueAsString(payload)), headers()).body
		return envelope(created.text("id") ?: throw Rejected(Tool.DOCUMENSO, "envelope/use returned no id"))
	}

	fun envelope(id: String, interactive: Boolean = false): Envelope {
		val e = (if (interactive) quick else http).get("$api/envelope/${HttpJson.encode(id)}", headers()).body
		return Envelope(
			e.text("id")!!, e.text("type") ?: "DOCUMENT", e.text("status") ?: "DRAFT", e.text("externalId"),
			e.path("recipients").toList().filter { it.text("role") == "SIGNER" }.map {
				Signer(it.path("id").asInt(), it.text("email") ?: "", "${baseUrl.trimEnd('/')}/sign/${it.text("token")}", it.text("signingStatus") ?: "NOT_SIGNED", it.text("rejectionReason"))
			},
			e.path("envelopeItems").toList().sortedBy { it.path("order").asInt() }.mapNotNull { it.text("id") },
			e.text("completedAt"),
		)
	}

	fun signedPdf(itemId: String): ByteArray = http.download("$api/envelope/item/${HttpJson.encode(itemId)}/download?version=signed", headers())

	fun remind(envelopeId: String, recipientIds: List<Int>) {
		http.postJson("$api/envelope/redistribute", mapOf("envelopeId" to envelopeId, "recipients" to recipientIds), headers())
	}

	fun cancel(envelopeId: String, reason: String) {
		http.postJson("$api/envelope/cancel", mapOf("envelopeId" to envelopeId, "reason" to reason), headers())
	}

	fun delete(envelopeId: String) {
		http.postJson("$api/envelope/delete", mapOf("envelopeId" to envelopeId), headers())
	}

	private fun headers() = mapOf("Authorization" to token)
}
