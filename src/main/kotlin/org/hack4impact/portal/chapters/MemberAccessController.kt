package org.hack4impact.portal.chapters

import org.hack4impact.portal.members.MemberHomeQueries
import org.hack4impact.portal.members.MyAccess
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@RestController
class MemberAccessController(private val access: ChapterAccess, private val chapters: ChapterQueries, private val homes: MemberHomeQueries) {
	@GetMapping("/api/chapters/{code}/members/{personId}/access")
	fun access(@AuthenticationPrincipal user: OidcUser, @PathVariable code: String, @PathVariable personId: UUID): List<MyAccess> {
		val (_, chapter) = access.manage(user, code)
		if (!chapters.isMember(chapter.id, personId)) throw ResponseStatusException(HttpStatus.NOT_FOUND, "Not a member of this chapter")
		return homes.access(personId, chapter.id, own = false)
	}
}
