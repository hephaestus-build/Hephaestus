package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.mentor.spi.ProblemAnswers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CredentialForm;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Bounded authorized history; detail always rechecks the same developer scope. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultHistoryContentSource implements ContentSource {
    public static final String OUTPUT_KEY = OUTPUT_PREFIX + "results_history.json";
    /**
     * One item path, which a {@code read} of the turn's context folder stages on demand: one canonical lowercase id.
     */
    private static final Pattern DETAIL_KEY = Pattern.compile(
            "inputs/context/results_history/([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})\\.json");

    static final int OVERVIEW_MAX_CHARS = 48_000;
    static final int DETAIL_MAX_CHARS = 32_000;
    private static final int LIMIT = 90;
    private final AssessmentPort assessments;
    private final ProblemAnswers answers;
    private final ObjectMapper objectMapper;
    private final HistoryCopies copies;
    private final ConversationConsentGate consentGate;

    @Override
    public boolean supports(ConversationContextRequest request) {
        return true;
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void contribute(ConversationContextRequest request, Map<String, byte[]> files) {
        ObjectNode payload = buildPayload(request.workspaceId(), request.developerId());
        payload.path("results").forEach(row -> name(row, request.sources(), OUTPUT_KEY));
        files.put(OUTPUT_KEY, objectMapper.writeValueAsBytes(payload));
    }

    /** One listed result's detail, read now for the developer; {@code NOT_FOUND} when it is not theirs to read. */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<JsonNode> read(
            long workspaceId, long accountId, String path, ConversationContextRequest.Sources sources) {
        return resultIdOf(path).map(id -> {
            ObjectNode document = inspect(workspaceId, accountId, id);
            if (document.has("result")) name(document.path("result"), sources, path);
            return document;
        });
    }

    /** The result is the only source of its row: the row names the reviewed work by reference and not by its title. */
    private static void name(JsonNode row, ConversationContextRequest.Sources sources, String file) {
        sources.result(UUID.fromString(row.path("resultId").asString()), file);
    }

    public static String resourceOf(UUID resultId) {
        return OUTPUT_PREFIX + "results_history/" + resultId + ".json";
    }

    public static Optional<UUID> resultIdOf(String key) {
        var match = DETAIL_KEY.matcher(key);
        if (!match.matches()) return Optional.empty();
        try {
            return Optional.of(UUID.fromString(match.group(1)));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    public ObjectNode buildPayload(Long workspaceId, Long developerId) {
        Instant now = Instant.now();
        var selected = assessments.observations(workspaceId, developerId, now.minus(90, ChronoUnit.DAYS), LIMIT);
        var root = objectMapper.createObjectNode().put("readAt", now.toString());
        root.put(
                "about",
                "This is a bounded history. When coverage.omittedForSource is above zero, the review recorded "
                        + "observations that the conversation cannot show.");
        root.putObject("coverage")
                .put("scope", "AUTHORIZED_RESULTS_ABOUT_DEVELOPER")
                .put("lookbackDays", 90)
                .put("maxEntries", LIMIT)
                .put("hasMore", selected.hasMore())
                .put("omittedForSource", selected.withheld());
        consentGate.writeUntrustedEnvelope(root);
        var rows = root.putArray("results");
        var answered = answered(workspaceId, developerId, selected.entries());
        int omittedForSize = 0;
        for (var entry : selected.entries()) {
            copies.record(entry.custody());
            var row = describe(entry, answered, false);
            rows.add(row);
            if (objectMapper.writeValueAsString(root).length() > OVERVIEW_MAX_CHARS) {
                rows.remove(rows.size() - 1);
                omittedForSize++;
            }
        }
        root.put("omittedForSize", omittedForSize);
        return root;
    }

    ObjectNode inspect(long workspaceId, long developerId, UUID resultId) {
        var root = objectMapper.createObjectNode().put("readAt", Instant.now().toString());
        var selected = assessments.quotedObservation(workspaceId, developerId, resultId);
        if (selected.isEmpty()) return root.put("status", "NOT_FOUND");
        var entry = selected.get();
        copies.record(entry.custody());
        consentGate.writeUntrustedEnvelope(root);
        root.put("status", "FOUND");
        var row = describe(entry, answered(workspaceId, developerId, List.of(entry)), true);
        root.set("result", row);
        if (objectMapper.writeValueAsString(root).length() > DETAIL_MAX_CHARS) {
            row.remove(List.of("evidence", "example", "explanation", "criteria", "problems", "openQuestions"));
            row.put("detailLoaded", false);
            root.put("status", "INCOMPLETE");
        }
        return root;
    }

    /** The reviewed work as its source names it now, under one key in every list; absent when it no longer can. */
    static void putWork(ObjectNode row, @Nullable ItemLabel work) {
        if (work == null) return;
        putWork(row, work.title(), work.number(), work.url());
    }

    private static void putWork(ObjectNode row, String title, @Nullable Integer number, @Nullable String url) {
        var named = row.putObject("work").put("title", title);
        if (number != null) named.put("number", number);
        if (url != null) named.put("url", url);
    }

    private Map<UUID, FeedbackResolution> answered(
            long workspaceId, long developerId, List<AssessmentPort.Observation> entries) {
        return answers.answeredNow(
                workspaceId,
                developerId,
                entries.stream()
                        .flatMap(entry -> entry.problems().stream())
                        .map(AssessmentPort.Problem::problemId)
                        .distinct()
                        .toList());
    }

    /**
     * The problems of a result. The overview names an answered problem without its words, so that Hephaestus does not
     * raise it; the detail keeps the words, for a question about them.
     */
    private ArrayNode problems(
            AssessmentPort.Observation entry, Map<UUID, FeedbackResolution> answered, boolean detail) {
        var problems = objectMapper.createArrayNode();
        for (var problem : entry.problems()) {
            var answer = answered.get(problem.problemId());
            ObjectNode row = answer == null || detail
                    ? objectMapper.valueToTree(problem)
                    : objectMapper
                            .createObjectNode()
                            .put("problemId", problem.problemId().toString());
            if (answer != null) row.putObject("developerResponse").put("resolution", answer.name());
            problems.add(row);
        }
        return problems;
    }

    /**
     * Why the result no longer holds, in the words that the field guide of a conversation explains. A mark has no
     * reason here: {@code activeMarks} names it.
     */
    private static @Nullable String endReason(@Nullable NoLongerHolds lapsed) {
        if (lapsed == null) return null;
        return switch (lapsed) {
            case MARKED_INCORRECT -> null;
            case NEWER_RESULT -> "REPLACED";
            case WORK_GONE -> "REMOVED";
            case WORK_CHANGED -> "WORK_CHANGED";
        };
    }

    private ObjectNode describe(
            AssessmentPort.Observation entry, Map<UUID, FeedbackResolution> answered, boolean detail) {
        var row = objectMapper
                .createObjectNode()
                .put("resultId", entry.resultId().toString())
                .put("reviewId", entry.reviewId().toString())
                .put("practiceSlug", entry.practiceSlug())
                .put("practiceName", entry.practiceName())
                .put("practiceVersion", entry.practiceVersion())
                .put("itemKind", entry.itemKind())
                .put("outcome", entry.outcome().name())
                .put("recordedAt", entry.recordedAt().toString())
                .put("resource", resourceOf(entry.resultId()));
        Long itemId = entry.itemId();
        if (itemId != null) row.put("itemId", Long.toString(itemId));
        String itemVersion = entry.revision();
        if (itemVersion != null) row.put("itemVersion", itemVersion);
        String endReason = endReason(entry.lapsed());
        if (endReason != null) row.put("endReason", endReason);
        var work = entry.work();
        if (work != null) putWork(row, work.name(), work.number(), work.url());
        row.set("activeMarks", objectMapper.valueToTree(entry.activeMarks()));
        Instant capturedAt = entry.capturedAt();
        if (capturedAt != null) row.put("capturedAt", capturedAt.toString());
        row.put("storedWorkVersion", entry.storedWorkVersion().name());
        // The summary and each problem's summary are what the practice page lists for this result.
        // The result's own words can state an answered problem, so the overview leaves them out with it.
        if (detail
                || entry.problems().stream()
                        .map(AssessmentPort.Problem::problemId)
                        .noneMatch(answered::containsKey)) row.put("summary", entry.summary());
        var notRead = entry.notRead();
        if (notRead != null) row.put("notRead", notRead);
        row.set("problems", problems(entry, answered, detail));
        if (detail) {
            row.put("explanation", entry.explanation());
            row.set("criteria", objectMapper.valueToTree(entry.criteria()));
            row.set("evidence", objectMapper.valueToTree(entry.evidence()));
            row.set("example", objectMapper.valueToTree(entry.example()));
            if (entry.facts() != null) row.set("facts", CredentialForm.withoutValues(entry.facts()));
            row.set("openQuestions", objectMapper.valueToTree(entry.openQuestions()));
        }
        return row;
    }
}
