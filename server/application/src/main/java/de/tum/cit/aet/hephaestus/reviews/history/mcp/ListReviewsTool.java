package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import de.tum.cit.aet.hephaestus.accounts.account.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpToolFor;
import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTools;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewListSort;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewSummaryController;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSignals;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewWorkflowState;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewPracticeStage;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.dto.ReviewWorkflowDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewQueueState;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.Validator;
import jakarta.validation.constraints.Min;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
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
 * reads them. A review counts its Workflows by state; {@code get_review} lists each one, so a page stays small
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
               "signal": {"type":"string","enum":["ATTEMPT","NO_CHECK","INCORRECT","MET","NOT_MET","DOES_NOT_APPLY","COULD_NOT_DETERMINE","ANSWERED","DISAGREE","NOT_APPLICABLE","ADDRESSED","UNHELPFUL","HELPFUL"],
                          "description":"Match assigned practices on operational reviews. NO_CHECK means a stopped attempt without a result. INCORRECT means an active mark. Answer filters match only current answers open to admins."},
               "practiceVersionId":{"type":"string","pattern":"^[1-9][0-9]*$","description":"The version assigned to the attempt. Implies signal ATTEMPT."},
               "daily":{"type":"boolean","description":"Count the same matches by UTC day of review creation. Implies ATTEMPT without a signal. Only days with matches appear."},
               "reviewId":{"type":"string","format":"uuid","description":"One review. Implies signal ATTEMPT for its result IDs."},
               "page": {"type": "integer", "minimum": 0, "description": "Zero-based page of 8 reviews"},
               "status": {"type": "array", "items": {"type": "string", "enum": ["QUEUED", "RUNNING", "COMPLETE", "PARTIAL", "FAILED", "CANCELLED"]},
                          "description": "Only reviews in one of these statuses"},
               "queueState": {"type": "string", "enum": ["WAITING", "RUNNING"],
                              "description": "Only reviews that wait or run now, as the queue counts them"},
               "itemId": {"type": "string", "pattern": "^[1-9][0-9]*$", "description": "Only the reviews of one item: the item.id of an earlier result"},
               "practiceSlug": {"type": "string", "description": "With a signal, match the assigned practice. Otherwise match a result of this practice"},
               "groupSlug": {"type": "string", "description": "With a signal, match assigned practices of this group. Otherwise match results of the group"},
               "kind": {"type": "string", "enum": ["ITEM", "TRIAL"]},
               "from": {"type": "string", "format": "date-time", "description": "Only reviews created at or after this time"},
               "to": {"type": "string", "format": "date-time", "description": "Only reviews created before this time"},
               "sort": {"type": "string", "enum": ["NEWEST", "OLDEST"], "description": "By creation time; NEWEST by default"}}}
            """;

    private static final String OUTPUT_SCHEMA = """
            {"type": "object", "required": ["reviews", "page", "hasMore", "days"], "additionalProperties": false,
             "properties": {"page": {"type": "integer"}, "hasMore": {"type": "boolean"},
               "days":{"type":"array","items":{"type":"object","description":"UTC day, distinct reviews, attempts, distinct new results and distinct matching feedback for answer filters."}},
               "reviews": {"type": "array", "items": {"type": "object",
                 "description": "With a signal, one row per matching result and feedbackId, or per assignment without a result, with reviewId, practiceSlug, practiceVersionId, status, itemState and checkId when present. Otherwise one review with the fields of the page's list. results counts its outcomes. workflowCounts says how many of its Workflows have each state, and get_review lists them. practiceCounts does the same for the practices of a test. contentState HIDDEN: a board review, which counts neither"}}}}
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
                        + " reason, outcome counts, model and how many Workflows have each state. Filter by status, queue state, item, practice,"
                        + " group or time to find the reviews you need instead of paging through all of them: for"
                        + " example status FAILED for failures, or queueState WAITING for what waits now. Then call"
                        + " get_review for each practice. To investigate weak reviews, set signal to DISAGREE,"
                        + " UNHELPFUL, INCORRECT or NO_CHECK. Open feedbackId with get_review_feedback and checkId"
                        + " with get_review_check. Use daily=true for counts with the same filters. Signal searches"
                        + " exclude trials and personal reviews. Attempts and daily counts include only work and evidence"
                        + " you can read. Narrow large searches with from and to."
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

    /** The page's row, with counts in place of the lists of Workflows and practices. */
    static Map<String, Object> row(JsonMapper jsonMapper, ReviewSummaryDTO review) {
        var row = McpTools.fields(jsonMapper, review);
        row.remove("workflows");
        row.remove("practices");
        row.put("workflowCounts", counts(ReviewWorkflowState.class, review.workflows(), ReviewWorkflowDTO::state));
        row.put("practiceCounts", counts(ReviewPracticeStage.class, review.practices(), ReviewPracticeDTO::status));
        return row;
    }

    /** The rows by state, in the order of the enum. */
    private static <S extends Enum<S>, R> Map<String, Integer> counts(
            Class<S> states, List<R> rows, Function<R, S> state) {
        var counts = new EnumMap<S, Integer>(states);
        for (var row : rows) counts.merge(state.apply(row), 1, Integer::sum);
        var named = new LinkedHashMap<String, Integer>();
        counts.forEach((name, count) -> named.put(name.name(), count));
        return named;
    }

    record Result(List<Map<String, Object>> reviews, int page, boolean hasMore, List<ReviewSignals.Day> days) {}
}
