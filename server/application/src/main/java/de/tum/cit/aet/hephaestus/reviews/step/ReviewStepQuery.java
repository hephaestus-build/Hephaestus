package de.tum.cit.aet.hephaestus.reviews.step;

import com.google.common.base.Splitter;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeWorkflows;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowMetaDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCostDTO;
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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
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
    private final PracticeVersions practices;
    private final PracticeWorkflows workflows;
    private final JsonMapper json;

    /** Used by capture while the caller owns the job and its current copy. */
    public boolean hasKeptAnswer(long workspaceId, UUID jobId, UUID copyId) {
        owners.ofWorkspaceJob(workspaceId);
        return steps.hasKeptAnswer(workspaceId, jobId, copyId);
    }

    public List<ReviewStepView> ofReview(long workspaceId, UUID reviewId) {
        return read(workspaceId, reviewId, null, null);
    }

    public List<ReviewStepView> ofPractices(long workspaceId, UUID reviewId, Set<String> practiceSlugs) {
        return practiceSlugs.isEmpty() ? List.of() : read(workspaceId, reviewId, null, practiceSlugs);
    }

    public Optional<ReviewStepView> one(long workspaceId, UUID reviewId, UUID id) {
        return read(workspaceId, reviewId, id, null).stream().findFirst();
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
        var versions = practices.versions(workspaceId, steps.findPracticeVersions(workspaceId, reviewId));
        var shown = versions.values().stream()
                .filter(version -> practiceSlugs == null || practiceSlugs.contains(version.practiceSlug()))
                .collect(Collectors.toMap(VersionFacts::id, VersionFacts::practiceSlug));
        var frozen = new LinkedHashMap<String, WorkflowMetaDTO>();
        steps.findWorkflowMetadata(workspaceId, reviewId)
                .forEach(text -> json.readValue(text, META).forEach(frozen::putIfAbsent));
        if (!frozen.isEmpty())
            return frozen.entrySet().stream()
                    .flatMap(entry -> {
                        var path = Splitter.on('/').splitToList(entry.getKey());
                        var name = path[path.size() - 1];
                        if (path.size() == 1 && (name.equals("review") || name.equals("default")))
                            return name.equals("default") || practiceSlugs == null
                                    ? Stream.of(new ReviewCallsDTO.WorkflowDTO(null, name, entry.getValue()))
                                    : Stream.empty();
                        var owner = shown.entrySet().stream()
                                .filter(version -> path.get(0).equals(version.getValue())
                                        || (version.getValue().equals("default")
                                                && path.get(0).equals("practice-" + version.getKey())))
                                .map(Map.Entry::getValue)
                                .findFirst()
                                .orElse(null);
                        if (owner == null) return Stream.empty();
                        return Stream.of(new ReviewCallsDTO.WorkflowDTO(owner, name, entry.getValue()));
                    })
                    .toList();
        var metadata = new ArrayList<ReviewCallsDTO.WorkflowDTO>();
        var root = new ClassPathResource("workflows/review.ts");
        if (practiceSlugs == null && root.exists()) {
            try {
                metadata.add(new ReviewCallsDTO.WorkflowDTO(
                        null, "review", workflows.meta(root.getContentAsString(StandardCharsets.UTF_8))));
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
                    metadata.add(new ReviewCallsDTO.WorkflowDTO(slug, workflow.name(), meta));
                    workflow.files().entrySet().stream()
                            .filter(file -> file.getKey().matches("(workflows/[^/]+/)+workflow\\.ts"))
                            .sorted(Map.Entry.comparingByKey())
                            .forEach(file -> metadata.add(new ReviewCallsDTO.WorkflowDTO(
                                    slug, workflowName(file.getKey()), workflows.meta(file.getValue()))));
                });
        return List.copyOf(metadata);
    }

    private static String workflowName(String entry) {
        var parts = Splitter.on('/').splitToList(entry);
        return parts[parts.size() - 2];
    }

    private List<ReviewStepView> read(
            long workspaceId, UUID reviewId, @Nullable UUID id, @Nullable Set<String> practiceSlugs) {
        owners.ofWorkspaceJob(workspaceId);
        var all = steps.findSteps(workspaceId, reviewId, id);
        var versions = practices.versions(
                workspaceId,
                all.stream()
                        .map(Row::getPracticeVersionId)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        if (practiceSlugs != null) {
            all = all.stream()
                    .filter(row -> {
                        var slug = slug(row, versions);
                        return slug != null && practiceSlugs.contains(slug);
                    })
                    .toList();
        }
        var shown = all.stream().map(Row::getId).collect(Collectors.toSet());
        return all.stream()
                .map(row -> view(
                        row,
                        slug(row, versions),
                        practiceSlugs == null || shown.contains(row.getParentId()) ? row.getParentId() : null))
                .toList();
    }

    private static @Nullable String slug(Row row, Map<Long, VersionFacts> versions) {
        Long versionId = row.getPracticeVersionId();
        if (versionId == null) return null;
        var version = versions.get(versionId);
        return version == null ? null : version.practiceSlug();
    }

    private ReviewStepView view(Row row, @Nullable String slug, @Nullable UUID parent) {
        String model = row.getModel();
        String effort = row.getEffort();
        String reason = row.getReason();
        String content = row.getContent();
        var cost = row.getCostUsd();
        var costView = row.getModelCalls() == 0
                ? null
                : new ReviewCostDTO(
                        cost == null || !row.getPriced() ? null : cost.toPlainString(),
                        row.getPriced(),
                        row.getIncludesUpperBound());
        return new ReviewStepView(
                row.getId(),
                row.getJobId(),
                row.getKey(),
                row.getInput(),
                row.getAttempt(),
                parent,
                ReviewStepKind.valueOf(row.getKind()),
                slug,
                row.getPhase(),
                row.getBranch(),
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
                content == null ? null : json.readTree(content));
    }
}
