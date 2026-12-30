package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ResultHistoryQueryService implements ResultHistoryQuery, ReviewContextResults {
    private final ResultRepository results;
    private final ResultContents contents;
    private final ResultMarkRepository marks;
    private final ReviewPracticeQueries practices;
    private final ReviewRepository reviews;
    private final ProductItemQuery items;
    private final ResultSourceAuthorization authorization;
    private final ResultCaptureTimes captureTimes;
    private final ResultHistoryRepository historyRows;
    private final AccountMembershipQuery memberships;
    private final JsonMapper json;

    @Override
    @Transactional(readOnly = true)
    public List<ResultHistoryEntry> forDeveloper(long workspaceId, long developerAccountId, Instant since, int limit) {
        limit(limit);
        if (!memberships.isActiveVisibleMember(workspaceId, developerAccountId)) return List.of();
        return history(
                workspaceId,
                historyRows.forDeveloper(workspaceId, developerAccountId, since, PageRequest.of(0, limit)),
                SourceUsePurpose.CONVERSATIONAL_MENTORING);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean recordedBetween(long workspaceId, long developerAccountId, Instant after, Instant through) {
        return memberships.isActiveVisibleMember(workspaceId, developerAccountId)
                && results.existsShownOfDeveloperBetween(workspaceId, developerAccountId, after, through);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ResultHistoryEntry> forItem(long workspaceId, long itemId, long practiceId, int limit) {
        limit(limit);
        if (items.find(workspaceId, itemId).isEmpty()) return List.of();
        return history(
                workspaceId,
                historyRows.forItem(workspaceId, itemId, practiceId, PageRequest.of(0, limit)),
                SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ResultHistoryEntry> find(
            long workspaceId, UUID resultId, long viewerAccountId, SourceUsePurpose purpose) {
        return readable(workspaceId, resultId, viewerAccountId, purpose);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, ResultHistoryEntry> findAll(
            long workspaceId, Collection<UUID> resultIds, long viewerAccountId, SourceUsePurpose purpose) {
        return readable(workspaceId, resultIds, viewerAccountId, purpose);
    }

    private Map<UUID, ResultHistoryEntry> readable(
            long workspaceId, Collection<UUID> resultIds, long viewerAccountId, SourceUsePurpose purpose) {
        if (resultIds.isEmpty() || !memberships.isActiveVisibleMember(workspaceId, viewerAccountId)) return Map.of();
        var ids = List.copyOf(Set.copyOf(resultIds));
        Map<UUID, ResultHistoryEntry> found = new HashMap<>();
        @Nullable Boolean administrator = null;
        // One read holds at most a history limit of rows, so its collection reads stay far below the bind limit.
        for (int from = 0; from < ids.size(); from += MAX_LIMIT) {
            var rows = results.findShownIn(workspaceId, ids.subList(from, Math.min(ids.size(), from + MAX_LIMIT)));
            // Only an operator reads another developer's result, so only such a row asks whether they administer.
            if (administrator == null
                    && purpose == SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW
                    && rows.stream().anyMatch(r -> !Objects.equals(r.getAboutAccountId(), viewerAccountId)))
                administrator = memberships.isAdministrator(workspaceId, viewerAccountId);
            boolean others = Boolean.TRUE.equals(administrator);
            history(
                            workspaceId,
                            rows.stream()
                                    .filter(r -> others || Objects.equals(r.getAboutAccountId(), viewerAccountId))
                                    .toList(),
                            purpose)
                    .stream()
                    .filter(ResultHistoryEntry::copyAuthorityComplete)
                    .forEach(entry -> found.put(entry.resultId(), entry));
        }
        return found;
    }

    private Optional<ResultHistoryEntry> readable(
            long workspaceId, UUID resultId, long viewerAccountId, SourceUsePurpose purpose) {
        return Optional.ofNullable(readable(workspaceId, List.of(resultId), viewerAccountId, purpose)
                .get(resultId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<ResultHistoryEntry> findOfProblem(
            long workspaceId, UUID problemId, long viewerAccountId, SourceUsePurpose purpose) {
        return contents.newestThatSaw(workspaceId, problemId)
                .flatMap(resultId -> readable(workspaceId, resultId, viewerAccountId, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public Set<UUID> reviewsReadAsContext(long workspaceId, UUID readerId, Collection<UUID> reviewIds) {
        return contextReviews(workspaceId, readerId, reviewIds);
    }

    @Override
    @Transactional(readOnly = true)
    public List<Result> readAsContext(long workspaceId, UUID readerId, List<Result> results) {
        return context(workspaceId, readerId, results);
    }

    private List<Result> context(long workspaceId, UUID readerId, List<Result> rows) {
        var context = contextReviews(
                workspaceId, readerId, rows.stream().map(Result::getReviewId).toList());
        return rows.stream().filter(row -> context.contains(row.getReviewId())).toList();
    }

    private Set<UUID> contextReviews(long workspaceId, UUID readerId, Collection<UUID> reviewIds) {
        var asked = Set.copyOf(reviewIds);
        if (asked.isEmpty()) return asked;
        var context = new HashSet<>(reviews.findIdsReadAsContext(workspaceId, asked));
        if (asked.contains(readerId)) context.add(readerId);
        return context;
    }

    private List<ResultHistoryEntry> history(long workspaceId, List<Result> rows, SourceUsePurpose purpose) {
        var read = new Read(workspaceId, rows, purpose);
        return rows.stream().map(read::entry).flatMap(Optional::stream).toList();
    }

    /**
     * One history read. What its rows show is read for all of them at once: their practice versions, work items,
     * reviews, custody and source decisions, problems, quotes, marks and capture times, and why a row no longer holds.
     * Only each work item's current version is read per item, and only for a result whose words may be read. Nothing
     * outlives the read, and the read writes nothing.
     */
    private final class Read {
        private final long workspaceId;
        private final List<Result> rows;
        private final Map<Long, PracticeVersionFacts> versionsById;
        private final Map<Long, ItemRef> itemsById;
        private final Map<UUID, Review> reviewsById = new HashMap<>();
        private final Map<UUID, ResultSourceAuthorization.Check> checks;
        private final Map<UUID, List<ResultMarkKind>> activeMarks = new HashMap<>();
        private final ResultContents.Facts facts;
        private final ResultContents.Words words;
        private final Map<Long, ProductItemQuery.CurrentWorkVersion> works = new HashMap<>();
        private @Nullable Map<UUID, Instant> captured;

        Read(long workspaceId, List<Result> rows, SourceUsePurpose purpose) {
            this.workspaceId = workspaceId;
            this.rows = rows;
            var listed = rows.stream()
                    .filter(r -> r.getPracticeVersionId() != null && r.getRevision() != null)
                    .toList();
            var versionIds = listed.stream()
                    .map(Result::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            versionsById = practices.versions(workspaceId, versionIds);
            itemsById = items.findAll(
                    workspaceId,
                    listed.stream().map(Result::getItemId).distinct().toList());
            var reviewIds = listed.stream().map(Result::getReviewId).distinct().toList();
            if (!reviewIds.isEmpty())
                reviews.findByWorkspaceIdAndIdIn(workspaceId, reviewIds)
                        .forEach(review -> reviewsById.put(review.getId(), review));
            // A row without its version, work item or review is not listed, and nothing else is read for it.
            var shown = listed.stream()
                    .filter(r -> PracticeVersionFacts.pinned(versionsById, r.getPracticeId(), r.getPracticeVersionId())
                                    != null
                            && itemsById.containsKey(r.getItemId())
                            && reviewsById.containsKey(r.getReviewId()))
                    .toList();
            checks = authorization.checkAll(
                    workspaceId, shown.stream().map(Result::facts).toList(), purpose);
            var ids = shown.stream().map(Result::getId).toList();
            facts = contents.facts(workspaceId, shown);
            if (!ids.isEmpty())
                for (var mark : marks.findByWorkspaceIdAndResultIdInOrderByCreatedAtDescIdDesc(workspaceId, ids)) {
                    if (mark.getRemovedAt() != null) continue;
                    var kinds = activeMarks.computeIfAbsent(mark.getResultId(), ignored -> new ArrayList<>());
                    if (!kinds.contains(mark.getKind())) kinds.add(mark.getKind());
                }
            // Only a result whose words may be read shows its problems and what its capture left out.
            var permitted = shown.stream()
                    .filter(result -> {
                        var check = checks.get(result.getId());
                        return check != null && check.permitted();
                    })
                    .toList();
            words = contents.words(workspaceId, permitted);
        }

        Optional<ResultHistoryEntry> entry(Result result) {
            var revision = result.getRevision();
            if (revision == null) return Optional.empty();
            var version =
                    PracticeVersionFacts.pinned(versionsById, result.getPracticeId(), result.getPracticeVersionId());
            var item = itemsById.get(result.getItemId());
            var review = reviewsById.get(result.getReviewId());
            var check = checks.get(result.getId());
            if (version == null || item == null || review == null || check == null) return Optional.empty();
            var custody = check.custody();
            boolean permitted = check.permitted();
            var children = words.problems().getOrDefault(result.getId(), List.of());
            // Only a result whose words may be read has its quotes read.
            var rests = words.quotes().get(result.getId());
            var questions = rests == null
                    ? List.<String>of()
                    : rests.evidence().openQuestions().stream()
                            .map(OpenQuestion::openQuestion)
                            .toList();
            var definition = version.definition();
            var criteria = definition.get("criteria");
            return Optional.of(new ResultHistoryEntry(
                    result.getId(),
                    result.getReviewId(),
                    result.getPracticeId(),
                    version.practiceSlug(),
                    definition.path("name").stringValue(null),
                    version.number(),
                    result.getItemId(),
                    item.kind().value(),
                    revision,
                    result.getAboutAccountId(),
                    result.getOutcome(),
                    facts.severities().get(result.getId()),
                    permitted ? result.getSummary() : null,
                    result.getRecordedAt(),
                    facts.lapsed().get(result.getId()),
                    permitted ? capturedAt(result) : null,
                    permitted ? storedWorkVersion(result) : ResultHistoryEntry.StoredWorkVersion.UNKNOWN,
                    activeMarks.getOrDefault(result.getId(), List.of()),
                    children,
                    questions,
                    words.notRead().get(result.getId()),
                    item,
                    review.getOrigin(),
                    permitted ? result.getExplanation() : null,
                    rests == null ? null : json.valueToTree(rests.evidence()),
                    rests == null || rests.example() == null ? null : json.valueToTree(rests.example()),
                    permitted ? result.getFacts() : null,
                    permitted ? criteria : null,
                    result.getEvidenceVersion(),
                    custody.sourceJobIds(),
                    custody.copiedIdentities(),
                    custody.repositoryIds(),
                    permitted));
        }

        ResultHistoryEntry.StoredWorkVersion storedWorkVersion(Result result) {
            // A row removed after the history read found it active is not compared.
            return switch (works.computeIfAbsent(
                    result.getItemId(), itemId -> items.currentWorkVersion(workspaceId, itemId))) {
                case ProductItemQuery.CurrentWorkVersion.Known known ->
                    known.value().equals(result.getRevision())
                            ? ResultHistoryEntry.StoredWorkVersion.SAME
                            : ResultHistoryEntry.StoredWorkVersion.DIFFERENT;
                case ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE ->
                    ResultHistoryEntry.StoredWorkVersion.UNKNOWN;
                case ProductItemQuery.CurrentWorkVersion.Removed.INSTANCE ->
                    ResultHistoryEntry.StoredWorkVersion.UNKNOWN;
            };
        }

        /** The capture time of the job that produced the result, read at once for every row whose words may be read. */
        @Nullable
        Instant capturedAt(Result result) {
            var known = captured;
            if (known == null) {
                known = captureTimes.of(workspaceId, rows, checks);
                captured = known;
            }
            return known.get(result.getId());
        }
    }

    private static void limit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT)
            throw new InvalidInputException("Use a history limit from 1 to " + MAX_LIMIT + ".");
    }
}
