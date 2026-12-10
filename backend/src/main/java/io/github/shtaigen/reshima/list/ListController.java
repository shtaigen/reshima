package io.github.shtaigen.reshima.list;

import io.github.shtaigen.reshima.common.error.BadRequestException;
import io.github.shtaigen.reshima.common.openapi.ProblemResponses;
import io.github.shtaigen.reshima.user.CurrentUser;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.math.BigDecimal;
import java.net.URI;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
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

/**
 * The active list, item add, quantity delta, status, edit and delete (ADR-007, lists and items), and the history
 * of archived weeks (ADR-007 History API) and the copy from it (ADR-007 Copy API).
 */
@RestController
class ListController {

    /** ADR-010: a shared cache must not store the list; the client keeps the ETag and the list itself. */
    static final String NO_STORE = "no-store";

    private static final String ETAG_DESCRIPTION = "Weak ETag of the list: W/\"<listId>-<revision>\"; opaque";
    private static final String CACHE_CONTROL_DESCRIPTION = "Always no-store";

    private final ListService listService;

    ListController(ListService listService) {
        this.listService = listService;
    }

    /**
     * FR-12 (member) with ETag and {@code If-None-Match} (ADR-010, NFR-06): 200 with the body, or 304 without a
     * body; both carry the current {@code ETag} and {@code Cache-Control: no-store}. The condition is parsed only
     * by {@link IfNoneMatch} from the raw header lines. Deliberately no {@code ResponseEntity}: Spring MVC would
     * check {@code If-None-Match} again for a 200 with an {@code ETag}, with its own lenient parser, and could turn
     * our 200 into a 304. Deliberately no {@code @ResponseStatus}: it is applied after the handler and would
     * overwrite the 304. The header value is never logged (NFR-02).
     */
    @GetMapping("/api/groups/{groupId}/lists/active")
    @Parameter(in = ParameterIn.HEADER, name = HttpHeaders.IF_NONE_MATCH, required = false,
            description = "ETag of a previous 200, sent back unchanged; `*` matches any active list",
            schema = @Schema(type = "string"))
    @ApiResponse(responseCode = "200", description = "The active list",
            content = @Content(mediaType = "application/json",
                    schema = @Schema(implementation = ActiveListResponse.class)),
            headers = {
                    @Header(name = HttpHeaders.ETAG, description = ETAG_DESCRIPTION,
                            schema = @Schema(type = "string")),
                    @Header(name = HttpHeaders.CACHE_CONTROL, description = CACHE_CONTROL_DESCRIPTION,
                            schema = @Schema(type = "string"))})
    @ApiResponse(responseCode = "304", description = "Not modified since the ETag in If-None-Match (no body)",
            content = @Content(),
            headers = {
                    @Header(name = HttpHeaders.ETAG, description = ETAG_DESCRIPTION,
                            schema = @Schema(type = "string")),
                    @Header(name = HttpHeaders.CACHE_CONTROL, description = CACHE_CONTROL_DESCRIPTION,
                            schema = @Schema(type = "string"))})
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @Nullable ActiveListResponse active(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                                        HttpServletRequest request, HttpServletResponse response) {
        IfNoneMatch condition = IfNoneMatch.parse(request.getHeaders(HttpHeaders.IF_NONE_MATCH));
        ActiveListView view = listService.active(user.id(), groupId, condition);
        response.setHeader(HttpHeaders.ETAG, view.etag().headerValue());
        response.setHeader(HttpHeaders.CACHE_CONTROL, NO_STORE);
        return switch (view) {
            case ActiveListView.Modified modified -> modified.body();
            case ActiveListView.NotModified notModified -> {
                response.setStatus(HttpStatus.NOT_MODIFIED.value());
                yield null;
            }
        };
    }

    /**
     * FR-18 list of archived weeks (member; ADR-007 History API): newest first ({@code closes_at desc, id desc},
     * NFR-05), each with {@code notBoughtCount} (BR-11). A member without archived weeks gets {@code []}. No
     * ETag and no {@code Cache-Control} from here: Spring Security's default cache headers stay. The literal
     * {@code archived} is preferred over {@code {listId}} by Spring MVC's pattern specificity.
     */
    @GetMapping("/api/groups/{groupId}/lists/archived")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    List<ArchivedListSummary> archivedWeeks(@Parameter(hidden = true) CurrentUser user,
                                            @PathVariable long groupId) {
        return listService.archivedWeeks(user.id(), groupId);
    }

    /**
     * FR-18 one archived week (member; ADR-007 History API): all its items in NFR-05 order; the client filters
     * (a query parameter is ignored). The ACTIVE list's id is 404 here, like a missing one. No ETag.
     */
    @GetMapping("/api/groups/{groupId}/lists/{listId}")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    ArchivedListResponse archivedWeek(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                                      @PathVariable long listId) {
        return listService.archivedWeek(user.id(), groupId, listId);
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
     * FR-19 copy from an archived week (member; ADR-007 Copy API): {@code listId} is the ACTIVE target,
     * {@code sourceListId} an ARCHIVED week of the group. 200, not 201: several items may be created. A missing or
     * null {@code sourceListId} or {@code itemIds} is 400 without {@code errors}. 409 {@code LIST_ARCHIVED} when the
     * target is closed (BR-12).
     */
    @PostMapping("/api/groups/{groupId}/lists/{listId}/copy")
    @ResponseStatus(HttpStatus.OK)
    @ApiResponse(responseCode = "400", description = ProblemResponses.BAD_REQUEST, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "401", description = ProblemResponses.UNAUTHORIZED, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "404", description = ProblemResponses.NOT_FOUND, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    @ApiResponse(responseCode = "409", description = ProblemResponses.CONFLICT, content = @Content(
            mediaType = ProblemResponses.MEDIA_TYPE, schema = @Schema(implementation = ProblemDetail.class)))
    CopyItemsResponse copyItems(@Parameter(hidden = true) CurrentUser user, @PathVariable long groupId,
                                @PathVariable long listId, @RequestBody CopyItemsRequest request) {
        Long sourceListId = request.sourceListId();
        long[] itemIds = request.itemIds();
        if (sourceListId == null || itemIds == null) {
            throw new BadRequestException();
        }
        return listService.copyItems(user, groupId, listId, sourceListId, itemIds);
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
