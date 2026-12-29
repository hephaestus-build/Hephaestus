package de.tum.cit.aet.hephaestus.reviews.step;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService.AdmissionIdentity;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepRepository.Row;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Effort;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.FailureReason;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.Model;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepView.State;
import de.tum.cit.aet.hephaestus.reviews.trace.dto.ReviewCallsDTO;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the journal after the caller has admitted the reader to the review. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReviewStepQuery {
    private static final TypeReference<Map<String, WorkflowMetaDTO>> META = new TypeReference<>() {};

    private final ReviewStepRepository steps;
    private final OwnerScope owners;
    private final Practices practices;
    private final PracticeWorkflows workflows;
    private final JsonMapper json;

    /** Used by capture while the caller owns the job and its current copy. */
    public boolean hasKeptAnswer(long workspaceId, UUID jobId, UUID copyId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.hasKeptAnswer(workspaceId, jobId, copyId);
    }

    public interface Failure {
        long getPracticeId();

        long getItems();

        long getTotal();

        UUID getId();

        UUID getJobId();

        String getReason();

        boolean getKept();

        @Nullable
        String getMessage();

        @Nullable
        String getPlace();
    }

    public List<Failure> failures(long workspaceId, UUID reviewId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.failures(workspaceId, reviewId);
    }

    public boolean acceptedFeedbackAnswer(AdmissionIdentity attempt, UUID reader, JsonNode answer) {
        owners.ofWorkspaceJob(attempt.workspaceId());
        return steps.acceptedFeedbackAnswer(
                attempt.workspaceId(), attempt.jobId(), reader, json.writeValueAsString(answer));
    }

    public @Nullable String failedFeedbackReason(AdmissionIdentity attempt, UUID reader) {
        owners.ofWorkspaceJob(attempt.workspaceId());
        return steps.failedFeedbackReason(attempt.workspaceId(), attempt.jobId(), reader)
                .orElse(null);
    }

    public List<ReviewStepView> ofReview(long workspaceId, UUID reviewId) {
        return read(workspaceId, reviewId, null, null, null);
    }

    public List<ReviewStepView> ofPractices(long workspaceId, UUID reviewId, Set<String> practiceSlugs) {
        return practiceSlugs.isEmpty() ? List.of() : read(workspaceId, reviewId, null, practiceSlugs, null);
    }

    public Optional<ReviewStepView> one(long workspaceId, UUID reviewId, UUID id) {
        return read(workspaceId, reviewId, id, null, null).stream().findFirst();
    }

    public List<ReviewStepView> feedback(long workspaceId, UUID reviewId, @Nullable UUID id, long reader) {
        return read(workspaceId, reviewId, id, null, reader);
    }

    public record CitationCall(UUID callId, @Nullable UUID problemId, int citationIndex, boolean example) {}

    public List<CitationCall> citationCalls(long workspaceId, UUID resultId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.citationCalls(workspaceId, resultId);
    }

    /** A place can point to another retained call of this job and copy. */
    public Set<UUID> visibleOrigins(long workspaceId, UUID id, Set<UUID> candidates) {
        if (candidates.isEmpty()) return Set.of();
        owners.ofWorkspaceJob(workspaceId);
        return steps.visibleOrigins(workspaceId, id, candidates);
    }

    public List<ReviewCallsDTO.WorkflowDTO> workflows(
            long workspaceId, UUID reviewId, @Nullable Set<String> practiceSlugs) {
        owners.ofWorkspaceJob(workspaceId);
        var frozen = new LinkedHashMap<String, WorkflowMetaDTO>();
        var groups = new LinkedHashMap<String, Set<String>>();
        for (var snapshot : steps.findWorkflowMetadata(workspaceId, reviewId)) {
            json.readValue(snapshot.getMetadata(), META).forEach(frozen::putIfAbsent);
            var held = snapshot.getPractices();
            if (held != null) {
                for (var entry : json.readTree(held).properties()) {
                    groups.computeIfAbsent(entry.getKey(), key -> new LinkedHashSet<>())
                            .addAll(strings(entry.getValue()));
                }
            }
        }
        if (!frozen.isEmpty()) {
            var metadata = new ArrayList<ReviewCallsDTO.WorkflowDTO>();
            frozen.forEach((name, meta) -> {
                var slugs = groups.getOrDefault(name.split("/", 2)[0], Set.of()).stream()
                        .filter(slug -> practiceSlugs == null || practiceSlugs.contains(slug))
                        .toList();
                if (practiceSlugs == null || !slugs.isEmpty() || name.equals("default"))
                    metadata.add(new ReviewCallsDTO.WorkflowDTO(slugs, name, meta));
            });
            return List.copyOf(metadata);
        }
        var versions = practices.versions(workspaceId, steps.findPracticeVersions(workspaceId, reviewId));
        var shown = versions.values().stream()
                .filter(version -> practiceSlugs == null || practiceSlugs.contains(version.practiceSlug()))
                .collect(Collectors.toMap(VersionFacts::id, VersionFacts::practiceSlug));
        var metadata = new ArrayList<ReviewCallsDTO.WorkflowDTO>();
        var root = new ClassPathResource("workflows/review.ts");
        if (practiceSlugs == null && root.exists()) {
            try {
                metadata.add(new ReviewCallsDTO.WorkflowDTO(
                        List.of(), "review", workflows.meta(root.getContentAsString(StandardCharsets.UTF_8))));
            } catch (IOException missing) {
                throw new IllegalStateException("Cannot read the review workflow.", missing);
            }
        }
        workflows.forVersions(workspaceId, shown.keySet()).entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .forEach(entry -> {
                    var workflow = entry.getValue();
                    var meta = workflow.meta();
                    if (meta == null) return;
                    var slug = Objects.requireNonNull(shown.get(entry.getKey()));
                    metadata.add(new ReviewCallsDTO.WorkflowDTO(List.of(slug), workflow.name(), meta));
                    workflow.files().entrySet().stream()
                            .filter(file -> file.getKey().matches("(workflows/[^/]+/)+workflow\\.ts"))
                            .sorted(Map.Entry.comparingByKey())
                            .forEach(file -> metadata.add(new ReviewCallsDTO.WorkflowDTO(
                                    List.of(slug), workflowName(file.getKey()), workflows.meta(file.getValue()))));
                });
        return List.copyOf(metadata);
    }

    private static String workflowName(String entry) {
        var parts = List.of(entry.split("/"));
        return parts.get(parts.size() - 2);
    }

    private List<ReviewStepView> read(
            long workspaceId,
            UUID reviewId,
            @Nullable UUID id,
            @Nullable Set<String> practiceSlugs,
            @Nullable Long reader) {
        owners.ofWorkspaceJob(workspaceId);
        var workReader = reader == null ? null : AfterReview.readerId(reviewId, reader, AfterReview.Place.WORK);
        var all = steps.findSteps(workspaceId, reviewId, id, reader, practiceSlugs != null, workReader);
        if (practiceSlugs == null)
            return all.stream()
                    .map(row -> view(row, slugs(row), row.getParentId()))
                    .toList();
        var shown = new LinkedHashMap<Row, List<String>>();
        for (var row : all) {
            var slugs = slugs(row);
            if (!slugs.isEmpty() && practiceSlugs.containsAll(slugs)) shown.put(row, slugs);
        }
        var shownIds = shown.keySet().stream().map(Row::getId).collect(Collectors.toSet());
        return shown.entrySet().stream()
                .map(entry -> {
                    var row = entry.getKey();
                    var parent = row.getParentId();
                    return view(row, entry.getValue(), shownIds.contains(parent) ? parent : null);
                })
                .toList();
    }

    private List<String> slugs(Row row) {
        String practices = row.getPractices();
        return practices == null ? List.of() : strings(json.readTree(practices));
    }

    private static List<String> strings(JsonNode list) {
        return list.valueStream().map(JsonNode::asString).toList();
    }

    private ReviewStepView view(Row row, List<String> slugs, @Nullable UUID parent) {
        String model = row.getModel();
        String effort = row.getEffort();
        String reason = row.getReason();
        String content = row.getContent();
        var cost = row.getCostUsd();
        var kind = ReviewStepKind.valueOf(row.getKind());
        var costView = row.getModelCalls() == 0 || (kind == ReviewStepKind.AGENT && row.getParentId() != null)
                ? null
                : new ReviewCostDTO(
                        cost == null || !row.getPriced() ? null : cost.toPlainString(),
                        row.getPriced(),
                        row.getIncludesUpperBound());
        return new ReviewStepView(
                row.getId(),
                row.getJobId(),
                row.getKey(),
                row.getAttempt(),
                parent,
                kind,
                slugs,
                row.getPhase(),
                model == null ? null : Model.valueOf(model),
                row.getModelName(),
                effort == null ? null : Effort.valueOf(effort),
                State.valueOf(row.getStatus()),
                row.getAskedAt(),
                row.getStartedAt(),
                row.getEndedAt(),
                row.getModelCalls(),
                row.getInputTokens(),
                row.getCachedTokens(),
                row.getOutputTokens(),
                costView,
                row.getRefusedAnswers(),
                reason == null ? null : FailureReason.valueOf(reason),
                content == null ? null : json.readTree(content),
                row.getPrivateCall(),
                row.getHasContent());
    }
}
