package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.BadRequestException;
import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.math.BigDecimal;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The active list, item add, quantity delta, status, edit and delete (ADR-007, lists and items). */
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

    /**
     * FR-15 quantity delta (member, BR-07). A missing or null {@code delta} is 400 without {@code errors}, like
     * an unreadable one (ADR-007). 409 {@code LIST_ARCHIVED} when the list is closed (BR-12).
     */
    @PostMapping("/api/groups/{groupId}/lists/{listId}/items/{itemId}/quantity")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ItemResponse changeQuantity(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                                @PathVariable long listId, @PathVariable long itemId,
                                @RequestBody QuantityDeltaRequest request) {
        BigDecimal delta = request.delta();
        if (delta == null) {
            throw new BadRequestException();
        }
        return listService.changeQuantity(user, groupId, listId, itemId, delta);
    }

    /**
     * FR-15 mark bought or undo (member, BR-07): a {@code PUT} of the target status; the same status again is
     * 200 without a write (ADR-008). A missing or null {@code status} is 400 without {@code errors}.
     */
    @PutMapping("/api/groups/{groupId}/lists/{listId}/items/{itemId}/status")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ItemResponse setStatus(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                           @PathVariable long listId, @PathVariable long itemId,
                           @RequestBody ItemStatusRequest request) {
        ItemStatus status = request.status();
        if (status == null) {
            throw new BadRequestException();
        }
        return listService.setStatus(user, groupId, listId, itemId, status);
    }

    /**
     * FR-14 edit (the item's author or an ADMIN, BR-07): a full replacement of name, unit, category and note with
     * the item's {@code version} (BR-14). A missing or null {@code unit}, {@code category} or {@code version} is
     * 400 without {@code errors} (ADR-007). 403 for anyone else; 409 {@code LIST_ARCHIVED} (BR-12) before 409
     * {@code STALE_VERSION}; the same values are 200 without a write.
     */
    @PutMapping("/api/groups/{groupId}/lists/{listId}/items/{itemId}")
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
    ItemResponse editItem(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                          @PathVariable long listId, @PathVariable long itemId,
                          @RequestBody EditItemRequest request) {
        Unit unit = request.unit();
        Category category = request.category();
        Long version = request.version();
        if (unit == null || category == null || version == null) {
            throw new BadRequestException();
        }
        return listService.editItem(user, groupId, listId, itemId, unit, category, version, request);
    }

    /**
     * FR-16 delete (the item's author or an ADMIN, BR-07; IT-04): 204 without a body. 403 for anyone else; 409
     * {@code LIST_ARCHIVED} (BR-12); a repeated delete is 404.
     */
    @DeleteMapping("/api/groups/{groupId}/lists/{listId}/items/{itemId}")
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
    void deleteItem(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                    @PathVariable long listId, @PathVariable long itemId) {
        listService.deleteItem(user, groupId, listId, itemId);
    }
}
