package de.tum.cit.aet.hephaestus.mentor.feedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AfterReview;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkflowFeedbackEarlier {
    private static final int WORK_LIMIT = 4;
    private final ResultHistoryQuery history;
    private final ResultProofMapper proof;
    private final ProductReferenceQuery references;
    private final ResultRepository results;
    private final Results heldResults;

    List<AfterReview.EarlierResult> of(Result current, String practice, PracticePageSupportReader.Selection window) {
        long workspace = current.getWorkspaceId();
        long person = Objects.requireNonNull(current.getDeveloperId());
        var candidates = window.evidence().stream()
                .filter(row -> row.getWorkspaceId() == workspace
                        && Objects.equals(row.getDeveloperId(), person)
                        && row.getPracticeId() == current.getPracticeId()
                        && row.getItemId() != current.getItemId()
                        && row.isAdmissibleProof())
                .toList();
        var allowed = readable(
                workspace, person, candidates.stream().map(Result::getId).toList());
        // The window is newest first. Keep its newest result on each work so repeated reviews cannot fill the limit.
        var works = new HashSet<Long>();
        var shown = candidates.stream()
                .filter(row -> allowed.containsKey(row.getId()) && works.add(row.getItemId()))
                .limit(WORK_LIMIT)
                .toList();
        return words(workspace, shown, row -> practice);
    }

    /** Reads the exact results that the model saw, with their original practice keys. */
    List<AfterReview.EarlierResult> recorded(long workspace, long person, long currentItem, Map<UUID, String> asked) {
        if (asked.isEmpty()) return List.of();
        var allowed = readable(workspace, person, asked.keySet());
        var shown = results.findByWorkspaceIdAndIdIn(workspace, asked.keySet()).stream()
                .filter(row ->
                        row.getItemId() != currentItem && row.isAdmissibleProof() && allowed.containsKey(row.getId()))
                .sorted(Comparator.comparing(Result::getRecordedAt)
                        .thenComparing(Result::getId)
                        .reversed())
                .toList();
        return words(workspace, shown, row -> Objects.requireNonNull(asked.get(row.getId())));
    }

    private List<AfterReview.EarlierResult> words(
            long workspace, List<Result> shown, Function<Result, String> practice) {
        if (shown.isEmpty()) return List.of();
        var names = references.modelItems(
                workspace, shown.stream().map(Result::getItemId).toList());
        var proofs = proof.snapshots(workspace, shown);
        return shown.stream()
                .map(row -> {
                    var stored = Objects.requireNonNull(proofs.get(row.getId()));
                    ItemRefDTO named = names.get(row.getItemId());
                    return new AfterReview.EarlierResult(
                            row.getId(),
                            practice.apply(row),
                            named == null || named.provider() == null ? null : named.label(),
                            row.getRecordedAt(),
                            stored.candidate().explanation(),
                            stored.problems().stream()
                                    .map(problem -> {
                                        var words = problem.candidate();
                                        return new AfterReview.Problem(
                                                words.summary(),
                                                words.explanation(),
                                                words.severity(),
                                                words.citations().stream()
                                                        .map(citation -> WorkflowFeedbackReaders.evidence(-1, citation))
                                                        .toList());
                                    })
                                    .toList());
                })
                .toList();
    }

    Map<UUID, Results.Held> hold(ReviewJob job, JsonNode planned) {
        var entries = planned.properties();
        if (entries.stream()
                .noneMatch(entry -> !entry.getValue().path("earlier").isEmpty())) return Map.of();
        var ids = entries.stream()
                .flatMap(entry -> sourceIds(entry.getValue()))
                .distinct()
                .toList();
        return heldResults.hold(job.getWorkspaceId(), ids);
    }

    @Nullable
    List<PersonCopyIdentity> copiedPeople(long workspace, long person, JsonNode plan) {
        var ids = sourceIds(plan).toList();
        var authorized = history.findAll(workspace, ids, person, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        if (!authorized.keySet().containsAll(ids)) return null;
        return authorized.values().stream()
                .flatMap(row -> row.copiedIdentities().stream())
                .distinct()
                .toList();
    }

    private static Stream<UUID> sourceIds(JsonNode plan) {
        return Stream.concat(
                plan.path("results").valueStream().map(value -> UUID.fromString(value.asString())),
                plan.path("earlier").propertyNames().stream().map(UUID::fromString));
    }

    Map<UUID, ResultHistoryEntry> readable(long workspace, long person, Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        var rows = history.findAll(workspace, ids, person, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY);
        return rows.values().stream()
                .filter(row -> !row.activeMarks().contains(ResultMarkKind.INCORRECT))
                .collect(Collectors.toUnmodifiableMap(ResultHistoryEntry::resultId, row -> row));
    }
}
