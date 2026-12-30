package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewAttemptHistory;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextPaths;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Retained executions about this developer, including failed captures; execution is separate from results. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewAttemptsContentSource implements ContentSource {
    public static final String OUTPUT_KEY = OUTPUT_PREFIX + "review_attempts.json";

    /** One item path, which a {@code read} of the turn's context folder stages on demand. */
    private static final Pattern ITEM_KEY =
            Pattern.compile("inputs/context/review_attempts/(pull_request|issue)/([1-9][0-9]{0,18})\\.json");

    private static final ItemKind DOCUMENT = new ItemKind("docs.document");

    static final int LOOKBACK_DAYS = 90;
    static final int MAX_ATTEMPTS = 20;
    private final ReviewAttemptHistory jobs;
    private final ReviewAssignmentQuery assignments;
    private final AssessmentPort assessments;
    private final List<ItemSourceAccess> sources;
    private final RegisteredItemLabels labels;
    private final ItemIndexService items;
    private final OutlineDocumentStates documents;
    private final ObjectMapper objectMapper;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    @Transactional(readOnly = true)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        var payload =
                render(request.workspaceId(), request.developerId(), Optional.empty(), request.sources(), OUTPUT_KEY);
        name(request.workspaceId(), payload, request.sources(), OUTPUT_KEY);
        files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
    }

    /** One pull request's or issue's retained reviews, read now; {@code NOT_FOUND} when none is the developer's. */
    @Override
    @Transactional(readOnly = true)
    public Optional<JsonNode> read(
            long workspaceId, long accountId, String path, ConversationContextRequest.Sources sources) {
        return selectionOf(path).map(selection -> {
            var document = render(workspaceId, accountId, Optional.of(selection), sources, path);
            name(workspaceId, document, sources, path);
            return document;
        });
    }

    /** Names the reviewed issues and pull requests, and the parent of each: a review has the title of its pull request. */
    private void name(long workspaceId, JsonNode document, ConversationContextRequest.Sources sources, String file) {
        var reviewed = items.findAll(
                        workspaceId,
                        document.findValues("itemId").stream()
                                .map(JsonNode::asLong)
                                .distinct()
                                .toList())
                .values();
        var parents = items.findAll(
                        workspaceId,
                        reviewed.stream()
                                .map(ItemRef::parentId)
                                .filter(Objects::nonNull)
                                .distinct()
                                .toList())
                .values();
        Stream.concat(reviewed.stream(), parents.stream()).forEach(item -> {
            Long sourceId = item.sourceId();
            if (sourceId != null && segmentOf(item.kind()).isPresent()) sources.scmItem(sourceId, file);
        });
    }

    public record ItemSelection(ItemKind kind, long sourceId) {}

    public static String resourceOf(ItemKind kind, long sourceId) {
        return segmentOf(kind)
                .map(segment -> ConversationContextPaths.reviewAttempts(segment, sourceId))
                .orElseThrow(() -> new IllegalArgumentException("This item kind has no SCM review resource"));
    }

    public static Optional<ItemSelection> selectionOf(String key) {
        var match = ITEM_KEY.matcher(key);
        if (!match.matches()) return Optional.empty();
        try {
            return Optional.of(new ItemSelection(
                    new ItemKind(match.group(1).equals("issue") ? "scm.issue" : "scm.pull_request"),
                    Long.parseLong(match.group(2))));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private static Optional<String> segmentOf(ItemKind kind) {
        return switch (kind.value()) {
            case "scm.pull_request" -> Optional.of("pull_request");
            case "scm.issue" -> Optional.of("issue");
            default -> Optional.empty();
        };
    }

    ObjectNode overview(long workspaceId, long developerId) {
        return render(workspaceId, developerId, Optional.empty(), ConversationContextRequest.Sources.NONE, OUTPUT_KEY);
    }

    private ObjectNode render(
            long workspaceId,
            long developerId,
            Optional<ItemSelection> selection,
            ConversationContextRequest.Sources sources,
            String file) {
        var now = Instant.now();
        var root = objectMapper.createObjectNode().put("readAt", now.toString());
        root.put(
                "about",
                "Runs of Hephaestus's automated practice review on the developer's own work, with their results in"
                        + " results_history.json. They are not reviews by people: the reviews the developer gave are in"
                        + " activity.json, and the latest review of each reviewer on their pull request is in its"
                        + " merge_readiness detail. COULD_NOT_CHECK means capture failed before the review measured a"
                        + " practice.");
        var coverage = root.putObject("coverage")
                .put("scope", "RETAINED_REVIEW_JOBS_ABOUT_DEVELOPER")
                .put("lookbackDays", LOOKBACK_DAYS)
                .put("maxEntries", MAX_ATTEMPTS);
        var candidates = jobs.recent(workspaceId, now.minus(LOOKBACK_DAYS, ChronoUnit.DAYS), 201);
        var read = candidates.stream().limit(200).toList();
        // Every run's assignments in one read; each work item's conversation permission once, however many runs it had.
        var runs = assignments.retained(
                workspaceId,
                read.stream()
                        .map(job -> new ReviewAssignmentQuery.RetainedRun(
                                job.reviewId(), job.id(), job.input().assignments()))
                        .toList());
        var assigned = runs.values().stream()
                .flatMap(List::stream)
                .filter(entry -> entry.people().contains(developerId))
                .map(ReviewAssignmentQuery.Retained::item)
                .distinct()
                .toList();
        var repositoryItems = assigned.stream()
                .filter(item -> item.kind().isRepositoryWork())
                .map(ItemRef::itemId)
                .collect(Collectors.toSet());
        var readable = assessments.readableAttempts(workspaceId, repositoryItems, developerId);
        var candidatesForReader = assigned.stream()
                .filter(documents::owns)
                .map(ItemRef::sourceId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        var live = documents.live(workspaceId, developerId, candidatesForReader);
        Map<ItemRef, Boolean> permitted = new HashMap<>();
        coverage.put("listingComplete", candidates.size() <= 200);
        var rows = root.putArray("attempts");
        List<Listed> listed = new ArrayList<>();
        // A run is attributed by the developer its review wrote on each assignment, not by what it can still execute: a
        // retired practice keeps its history. A run whose assignments cannot all be read is left out, and only this
        // flag
        // says so, so another developer's runs are not counted here.
        boolean attributionComplete = true;
        boolean withheld = false;
        for (var job : read) {
            UUID jobId = job.id();
            var asked = job.input().assignments();
            var retained = runs.getOrDefault(jobId, List.of());
            if (retained.isEmpty() || (!asked.isEmpty() && retained.size() != asked.size())) {
                attributionComplete = false;
                continue;
            }
            var pinned = retained.stream()
                    .filter(entry -> entry.people().contains(developerId))
                    .filter(entry -> selection.isEmpty()
                            || (entry.item().kind().equals(selection.get().kind())
                                    && Long.valueOf(selection.get().sourceId())
                                            .equals(entry.item().sourceId())))
                    .filter(entry -> !documents.owns(entry.item())
                            || (entry.item().sourceId() != null
                                    && live.contains(entry.item().sourceId())))
                    .filter(entry -> permitted.computeIfAbsent(entry.item(), this::permitsConversation))
                    .findFirst();
            if (pinned.isEmpty()) continue;
            var item = pinned.get().item();
            boolean accessible = !item.kind().isRepositoryWork() || readable.contains(item.itemId());
            if (!accessible && selection.isPresent()) {
                withheld = true;
                continue;
            }
            if (rows.size() == MAX_ATTEMPTS) {
                coverage.put("hasMore", true);
                break;
            }
            var row = rows.addObject()
                    .put("reviewId", job.reviewId().toString())
                    .put("jobId", jobId.toString())
                    .put("status", job.status().name())
                    .put("attempt", job.attempt())
                    .put("processingStatus", job.processingStatus().name())
                    .put("itemKind", item.kind().value())
                    .put("availableAt", job.availableAt().toString());
            if (job.startedAt() != null) row.put("startedAt", job.startedAt().toString());
            if (job.completedAt() != null)
                row.put("completedAt", job.completedAt().toString());
            if (!accessible) continue;
            row.put("itemId", Long.toString(item.itemId()));
            Long sourceId = item.sourceId();
            Optional<String> segment = segmentOf(item.kind());
            if (sourceId != null && segment.isPresent()) {
                row.put("reviewsResource", ConversationContextPaths.reviewAttempts(segment.get(), sourceId));
            }
            listed.add(new Listed(row, item, new AssessmentPort.ReviewedItem(job.reviewId(), item.itemId())));
        }
        coverage.put("attributionComplete", attributionComplete);
        if (!attributionComplete)
            coverage.put(
                    "attributionNote",
                    "Some retained runs in this workspace no longer show whose work they reviewed, so they are left"
                            + " out; this list may be missing runs about the developer.");
        Map<Long, ItemLabel> named = listed.isEmpty()
                ? Map.of()
                : labels(workspaceId, listed.stream().map(Listed::item).toList(), sources, file);
        listed.forEach(entry -> ResultHistoryContentSource.putWork(
                entry.row(), named.get(entry.item().itemId())));
        // Asked only for reviewed work the source still permits, once per review and item however many runs it had.
        Map<AssessmentPort.ReviewedItem, AssessmentPort.ReviewCheck> recorded = listed.isEmpty()
                ? Map.of()
                : assessments.reviewChecks(
                        workspaceId,
                        developerId,
                        listed.stream().map(Listed::reviewed).collect(Collectors.toSet()));
        listed.forEach(entry -> state(entry.row(), recorded.get(entry.reviewed())));
        // Absence is claimed only from a complete read: an unattributed run or a cut listing could be this item's.
        if (selection.isPresent() && rows.isEmpty())
            root.put(
                    "status",
                    !withheld && attributionComplete && candidates.size() <= 200 ? "NOT_FOUND" : "UNAVAILABLE");
        return root;
    }

    /**
     * Record the document even if the label is unavailable. The handoff checks that the original source still permits a read.
     */
    private Map<Long, ItemLabel> labels(
            long workspaceId, List<ItemRef> listed, ConversationContextRequest.Sources sources, String file) {
        var named = labels.modelLabels(workspaceId, listed);
        var reviewed = listed.stream()
                .filter(item -> item.kind().equals(DOCUMENT))
                .distinct()
                .toList();
        for (var document : reviewed) {
            Long sourceId = document.sourceId();
            sources.documentItem(document.itemId(), file);
            if (!documents.owns(document)) continue;
            if (sourceId != null) sources.outlineDocument(sourceId, file);
        }
        return named;
    }

    private boolean permitsConversation(ItemRef item) {
        return ItemSourceAccess.owner(sources, item)
                .filter(source -> source.permits(item, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isPresent();
    }

    private record Listed(ObjectNode row, ItemRef item, AssessmentPort.ReviewedItem reviewed) {}

    /**
     * The review's recorded state and assignments for the developer on this work, beside the run's own state. Left
     * out when the review cannot be read; the counts alone are left out when they cannot be complete.
     */
    private static void state(ObjectNode row, AssessmentPort.@Nullable ReviewCheck check) {
        if (check == null) return;
        var checkStatus = check.checkStatus();
        if (checkStatus != null) row.put("checkStatus", checkStatus.name());
        row.put("reviewStatus", check.reviewStatus());
        var stopReason = check.stopReason();
        if (stopReason != null) row.put("reviewStopReason", stopReason);
        var counts = check.counts();
        if (counts == null) return;
        row.putObject("assignmentCounts")
                .put("scope", "REVIEWED_ITEM")
                .put("total", counts.total())
                .put("judged", counts.judged())
                .put("withheld", counts.withheld())
                .put("pending", counts.pending());
    }
}
