package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The active list and item add (ADR-007, lists and items). */
@RestController
class ListController {

    private final ListService listService;

    ListController(ListService listService) {
        this.listService = listService;
    }

    /** FR-12 (member). */
    @GetMapping("/api/groups/{groupId}/lists/active")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ActiveListResponse active(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId) {
        return listService.active(user.id(), groupId);
    }

    /**
     * FR-13 (member). 409 {@code LIST_ARCHIVED} when the list is closed (BR-12); 409 {@code DUPLICATE} with the
     * existing item in {@code duplicate} (BR-06), unless {@code onDuplicate} is {@code ADD_SEPARATE}.
     */
    @PostMapping("/api/groups/{groupId}/lists/{listId}/items")
    @ResponseStatus(HttpStatus.CREATED)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ResponseEntity<ItemResponse> addItem(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                                         @PathVariable long listId, @RequestBody AddItemRequest request) {
        ItemResponse item = listService.addItem(user, groupId, listId, request);
        return ResponseEntity.created(URI.create("/api/groups/" + groupId + "/lists/" + listId + "/items/" + item.id()))
                .body(item);
    }
}
