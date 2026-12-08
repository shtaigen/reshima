package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.BadRequestException;
import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Members of a group (ADR-007): list, change a role, remove or leave. */
@RestController
@RequestMapping("/api/groups/{groupId}/members")
class MemberController {

    private final GroupService groupService;

    MemberController(GroupService groupService) {
        this.groupService = groupService;
    }

    /** FR-08. */
    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    List<MemberResponse> list(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId) {
        return groupService.members(user.id(), groupId);
    }

    /** FR-09 (ADMIN). A missing or null role is 400 without {@code errors}, like an unknown one (ADR-007). */
    @PutMapping("/{userId}/role")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    MemberResponse changeRole(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                              @PathVariable long userId, @RequestBody ChangeRoleRequest request) {
        Role role = request.role();
        if (role == null) {
            throw new BadRequestException();
        }
        return groupService.changeRole(user.id(), groupId, userId, role);
    }

    /** FR-10: another member (ADMIN) or the caller (leave, any member). */
    @DeleteMapping("/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    void remove(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId, @PathVariable long userId) {
        groupService.removeMember(user.id(), groupId, userId);
    }
}
