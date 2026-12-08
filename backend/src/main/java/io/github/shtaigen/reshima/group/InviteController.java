package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.BadRequestException;
import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Invites (ADR-007): create, list and revoke (ADMIN), join by code (any user). The code travels in the join
 * body, not in a URL, so it does not reach access logs.
 */
@RestController
class InviteController {

    private final InviteService inviteService;

    InviteController(InviteService inviteService) {
        this.inviteService = inviteService;
    }

    /** FR-06 (ADMIN). No body is read; one sent is ignored. */
    @PostMapping("/api/groups/{groupId}/invites")
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<InviteResponse> create(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId) {
        InviteResponse invite = inviteService.create(user.id(), groupId);
        return ResponseEntity.created(URI.create("/api/groups/" + groupId + "/invites/" + invite.id())).body(invite);
    }

    /** FR-06 (ADMIN): usable invites, newest first. */
    @GetMapping("/api/groups/{groupId}/invites")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    List<InviteResponse> list(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId) {
        return inviteService.list(user.id(), groupId);
    }

    /** FR-06 (ADMIN). Idempotent: an already revoked invite keeps its first {@code revoked_at}. */
    @DeleteMapping("/api/groups/{groupId}/invites/{inviteId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    void revoke(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId, @PathVariable long inviteId) {
        inviteService.revoke(user.id(), groupId, inviteId);
    }

    /**
     * FR-07 (any user): 200 with the group as {@code GET /api/groups/{id}} returns it. An unknown, expired or
     * revoked code is the ordinary 404. A missing, null or non-string code is 400 without {@code errors}.
     */
    @PostMapping("/api/invites/join")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    GroupResponse join(@Parameter(hidden = true) CurrentUser user, @RequestBody JoinRequest request) {
        String code = request.code();
        if (code == null) {
            throw new BadRequestException();
        }
        return inviteService.join(user.id(), code);
    }
}
