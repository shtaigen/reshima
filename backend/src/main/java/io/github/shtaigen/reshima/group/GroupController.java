package io.github.shtaigen.reshima.group;

import io.github.shtaigen.reshima.common.error.BadRequestException;
import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.net.URI;
import java.time.DayOfWeek;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Groups (ADR-007): create, list mine, get one, change settings. */
@RestController
@RequestMapping("/api/groups")
class GroupController {

    private final GroupService groupService;

    GroupController(GroupService groupService) {
        this.groupService = groupService;
    }

    /** FR-04. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<GroupResponse> create(@Parameter(hidden = true) CurrentUser user,
                                         @RequestBody CreateGroupRequest request) {
        GroupResponse group = groupService.create(user.id(), request.name());
        return ResponseEntity.created(URI.create("/api/groups/" + group.id())).body(group);
    }

    /** FR-05. */
    @GetMapping
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    List<GroupResponse> list(@Parameter(hidden = true) CurrentUser user) {
        return groupService.listOfCaller(user.id());
    }

    @GetMapping("/{groupId}")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    GroupResponse get(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId) {
        return groupService.get(user.id(), groupId);
    }

    /**
     * FR-11 (ADMIN): name and weekly schedule, a full replacement (ADR-007 "Group settings"). A missing or null
     * {@code closeDayOfWeek} is 400 without {@code errors}, like an unknown one.
     */
    @PutMapping("/{groupId}")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "403", description = ProblemResponses.FORBIDDEN, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    GroupResponse update(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                         @RequestBody UpdateGroupRequest request) {
        DayOfWeek day = request.closeDayOfWeek();
        if (day == null) {
            throw new BadRequestException();
        }
        return groupService.updateSettings(user.id(), groupId, request.name(), day, request.closeLocalTime(),
                request.timeZone());
    }
}
