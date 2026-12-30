package de.tum.cit.aet.hephaestus.reviews.mcp;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpScope;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.mcp.McpTools;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSignals;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryController;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQueueState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code list_reviews}: the newest reviews and where each stands, as {@code ReviewSummaryController.listReviews}
 * reads them. A review counts its practices by status; {@code get_review} lists each practice, so a page stays small
 * enough for a client's tool output.
 */
@Component
@McpToolFor(controller = ReviewSummaryController.class, method = "listReviews", scope = McpScope.PRACTICES_READ)
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class ListReviewsTool implements McpTool {

    static final int PAGE_SIZE = 8;

    private static final String INPUT_SCHEMA = """
            {"type": "object", "additionalProperties": false,
             "properties": {
               "signal": {"type":"string","enum":["ATTEMPT","NO_RESULT","INCORRECT","MET","NOT_MET","DOES_NOT_APPLY","COULD_NOT_DETERMINE","ANSWERED","DISAGREE","NOT_APPLICABLE","ADDRESSED","UNHELPFUL","HELPFUL"],
                          "description":"Match assigned practices on operational reviews. NO_RESULT means a stopped attempt without a result. INCORRECT means an active mark. Answer filters match only current answers open to admins."},
               "practiceVersionId":{"type":"string","pattern":"^[1-9][0-9]*$","description":"The version assigned to the attempt. Implies signal ATTEMPT."},
               "daily":{"type":"boolean","description":"Count the same matches by UTC day of review creation. Implies ATTEMPT without a signal. Only days with matches appear."},
               "reviewId":{"type":"string","format":"uuid","description":"One review. Implies signal ATTEMPT for its result IDs."},
               "page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 8 reviews"},
               "status": {"type": "array", "items": {"type": "string", "enum": ["QUEUED", "RUNNING", "COMPLETE", "PARTIAL", "FAILED", "CANCELLED"]},
                          "description": "Only reviews in one of these statuses"},
               "queueState": {"type": "string", "enum": ["WAITING", "HELD", "RUNNING"],
                              "description": "Only reviews whose job waits for a server, is held for budget, or runs now, as the queue counts them"},
               "itemId": {"type": "string", "pattern": "^[1-9][0-9]*$", "description": "Only the reviews of one item: the item.id of an earlier result"},
               "practiceSlug": {"type": "string", "description": "With a signal, match the assigned practice. Otherwise match a result of this practice"},
               "groupSlug": {"type": "string", "description": "With a signal, match assigned practices of this group. Otherwise match results of the group"},
               "kind": {"type": "string", "enum": ["ITEM", "SCAN", "TRIAL"]},
               "from": {"type": "string", "format": "date-time", "description": "Only reviews created at or after this time"},
               "to": {"type": "string", "format": "date-time", "description": "Only reviews created before this time"},
               "sort": {"type": "string", "enum": ["NEWEST", "OLDEST"], "description": "By creation time; NEWEST by default"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["reviews", "page", "hasMore", "days"], "additionalProperties": false,
             "properties": {"page": {"type": "integer"}, "hasMore": {"type": "boolean"},
               "withheld": {"type": "boolean", "description": "On signal and daily pages, true if access to work or evidence kept some attempts out of the results."},
               "days":{"type":"array","items":{"type":"object","description":"UTC day, distinct reviews, attempts, distinct new results and distinct matching feedback for answer filters."}},
               "reviews": {"type": "array", "items": {"type": "object",
                 "description": "With a signal, one row per matching result and feedbackId, or per assignment without a result, with reviewId, practiceSlug, practiceVersionId, status, itemState and resultId when present. Otherwise one review with the fields of the page's list. results counts its outcomes. practiceCounts says how many of its practices have each status; get_review lists each practice. contentState HIDDEN: a board review, which counts no practices"}}}}
            """;

    private final ReviewSummaryQueryService reviews;
    private final ReviewSignals signals;
    private final JsonMapper argumentMapper;
    private final JsonMapper jsonMapper;
    private final Validator validator;
    private final McpSchema.Tool definition;

    ListReviewsTool(
            ReviewSummaryQueryService reviews, ReviewSignals signals, JsonMapper jsonMapper, Validator validator) {
        this.reviews = reviews;
        this.signals = signals;
        this.argumentMapper = McpTools.withNulls(jsonMapper);
        this.jsonMapper = jsonMapper;
        this.validator = validator;
        this.definition = McpTools.readTool(
                jsonMapper,
                "list_reviews",
                "List reviews",
                "Lists practice reviews of this workspace, newest first, 8 to a page, with the work, status, stop"
                        + " reason, outcome counts, model and how many practices have each status. Filter by status, queue state, item, practice,"
                        + " group or time to find the reviews you need instead of paging through all of them: for"
                        + " example status FAILED for failures, or queueState WAITING for what waits now. Then call"
                        + " get_review for each practice. To investigate weak reviews, set signal to DISAGREE,"
                        + " UNHELPFUL, INCORRECT or NO_RESULT. Open feedbackId with get_review_feedback and resultId"
                        + " with get_review_result. Use daily=true for counts with the same filters. Signal searches"
                        + " exclude trials and personal reviews. Narrow large searches with from and to."
                        + McpTools.OUTSIDE_TEXT,
                INPUT_SCHEMA,
                OUTPUT_SCHEMA);
    }

    @Override
    public McpSchema.Tool definition() {
        return definition;
    }

    @Override
    @RequireAtLeastWorkspaceAdmin
    public McpSchema.CallToolResult call(Map<String, Object> arguments) {
        Arguments input = McpTools.input(argumentMapper, validator, arguments, Arguments.class);
        int page = input.page() == null ? 0 : input.page();
        var filter = new ReviewFilterParams(
                input.status() == null || input.status().isEmpty() ? null : input.status(),
                input.kind(),
                input.reviewId(),
                input.itemId(),
                input.practiceSlug(),
                input.groupSlug(),
                input.from(),
                input.to(),
                input.sort(),
                input.queueState());
        if (input.reviewId() != null
                || input.signal() != null
                || input.practiceVersionId() != null
                || Boolean.TRUE.equals(input.daily())) {
            return McpTools.result(signals.find(
                    WorkspaceContextHolder.getContext().id(),
                    SecurityUtils.getCurrentAccountId()
                            .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED)),
                    new ReviewSignals.Filter(
                            filter.validated(),
                            input.signal() == null ? ReviewSignals.Signal.ATTEMPT : input.signal(),
                            input.practiceVersionId()),
                    Boolean.TRUE.equals(input.daily()),
                    PageRequest.of(page, PAGE_SIZE)));
        }
        Sort.Direction direction = input.sort() == ReviewListSort.OLDEST ? Sort.Direction.ASC : Sort.Direction.DESC;
        Page<ReviewSummaryDTO> found = reviews.list(
                WorkspaceContextHolder.getContext().id(),
                filter.validated(),
                PageRequest.of(page, PAGE_SIZE, Sort.by(direction, "createdAt", "id")));
        return McpTools.result(new Result(
                found.getContent().stream()
                        .map(review -> row(jsonMapper, review))
                        .toList(),
                page,
                found.hasNext(),
                List.of()));
    }

    /** Review filters and the optional assignment and answer filters. */
    record Arguments(
            @Nullable @Min(0) Integer page,
            @Nullable List<ReviewStatus> status,
            @Nullable ReviewQueueState queueState,
            @Nullable Long itemId,
            @Nullable String practiceSlug,
            @Nullable String groupSlug,
            @Nullable ReviewKind kind,
            @Nullable Instant from,
            @Nullable Instant to,
            @Nullable ReviewListSort sort,
            @Nullable UUID reviewId,
            ReviewSignals.@Nullable Signal signal,
            @Nullable Long practiceVersionId,
            @Nullable Boolean daily) {}

    /** The page's row, with a count in place of the list of practices. */
    static Map<String, Object> row(JsonMapper jsonMapper, ReviewSummaryDTO review) {
        var row = McpTools.fields(jsonMapper, review);
        row.remove("practices");
        row.put("practiceCounts", counts(review.practices()));
        return row;
    }

    /** The practices of one review by status, in the order of the status enum. */
    static Map<String, Integer> counts(List<ReviewPracticeDTO> practices) {
        var counts = new EnumMap<ReviewPracticeStage, Integer>(ReviewPracticeStage.class);
        for (var practice : practices) {
            counts.merge(practice.status(), 1, Integer::sum);
        }
        var named = new LinkedHashMap<String, Integer>();
        counts.forEach((status, count) -> named.put(status.name(), count));
        return named;
    }

    record Result(List<Map<String, Object>> reviews, int page, boolean hasMore, List<ReviewSignals.Day> days) {}
}
