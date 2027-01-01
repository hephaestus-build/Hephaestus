package de.tum.cit.aet.hephaestus.reviews.check;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.OpenQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextChecks;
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
public class CheckHistoryQueryService implements CheckHistoryQuery, ReviewContextChecks {
    private final CheckRepository checks;
    private final CheckContents contents;
    private final CheckMarkRepository marks;
    private final ReviewPracticeQueries practices;
    private final ReviewRepository reviews;
    private final ProductItemQuery items;
    private final CheckSourceAuthorization authorization;
    private final CheckCaptureTimes captureTimes;
    private final CheckHistoryRepository historyRows;
    private final AccountMembershipQuery memberships;
    private final JsonMapper json;

    @Override
    @Transactional(readOnly = true)
    public List<CheckHistoryEntry> forDeveloper(long workspaceId, long developerAccountId, Instant since, int limit) {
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
                && checks.existsShownOfDeveloperBetween(workspaceId, developerAccountId, after, through);
    }

    @Override
    @Transactional(readOnly = true)
    public List<CheckHistoryEntry> forItem(long workspaceId, long itemId, long practiceId, int limit) {
        limit(limit);
        if (items.find(workspaceId, itemId).isEmpty()) return List.of();
        return history(
                workspaceId,
                historyRows.forItem(workspaceId, itemId, practiceId, PageRequest.of(0, limit)),
                SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CheckHistoryEntry> find(
            long workspaceId, UUID checkId, long viewerAccountId, SourceUsePurpose purpose) {
        return readable(workspaceId, checkId, viewerAccountId, purpose);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<UUID, CheckHistoryEntry> findAll(
            long workspaceId, Collection<UUID> checkIds, long viewerAccountId, SourceUsePurpose purpose) {
        return readable(workspaceId, checkIds, viewerAccountId, purpose);
    }

    private Map<UUID, CheckHistoryEntry> readable(
            long workspaceId, Collection<UUID> checkIds, long viewerAccountId, SourceUsePurpose purpose) {
        if (checkIds.isEmpty() || !memberships.isActiveVisibleMember(workspaceId, viewerAccountId)) return Map.of();
        var ids = List.copyOf(Set.copyOf(checkIds));
        Map<UUID, CheckHistoryEntry> found = new HashMap<>();
        @Nullable Boolean administrator = null;
        // One read holds at most a history limit of rows, so its collection reads stay far below the bind limit.
        for (int from = 0; from < ids.size(); from += MAX_LIMIT) {
            var rows = checks.findShownIn(workspaceId, ids.subList(from, Math.min(ids.size(), from + MAX_LIMIT)));
            // Only an operator reads another developer's check, so only such a row asks whether they administer.
            if (administrator == null
                    && purpose == SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW
                    && rows.stream().anyMatch(r -> !CheckRule.isAbout(r, viewerAccountId)))
                administrator = memberships.isAdministrator(workspaceId, viewerAccountId);
            boolean others = Boolean.TRUE.equals(administrator);
            history(
                            workspaceId,
                            rows.stream()
                                    .filter(r -> others || CheckRule.isAbout(r, viewerAccountId))
                                    .toList(),
                            purpose)
                    .stream()
                    .filter(CheckHistoryEntry::copyAuthorityComplete)
                    .forEach(entry -> found.put(entry.checkId(), entry));
        }
        return found;
    }

    private Optional<CheckHistoryEntry> readable(
            long workspaceId, UUID checkId, long viewerAccountId, SourceUsePurpose purpose) {
        return Optional.ofNullable(readable(workspaceId, List.of(checkId), viewerAccountId, purpose)
                .get(checkId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<CheckHistoryEntry> findOfProblem(
            long workspaceId, UUID problemId, long viewerAccountId, SourceUsePurpose purpose) {
        return contents.newestThatSaw(workspaceId, problemId)
                .flatMap(checkId -> readable(workspaceId, checkId, viewerAccountId, purpose));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReviewCheck> readAsContext(long workspaceId, UUID readerId, List<ReviewCheck> checks) {
        return context(workspaceId, readerId, checks);
    }

    private List<ReviewCheck> context(long workspaceId, UUID readerId, List<ReviewCheck> rows) {
        var context = contextReviews(
                workspaceId,
                readerId,
                rows.stream().map(ReviewCheck::getReviewId).toList());
        return rows.stream().filter(row -> context.contains(row.getReviewId())).toList();
    }

    private Set<UUID> contextReviews(long workspaceId, UUID readerId, Collection<UUID> reviewIds) {
        var asked = Set.copyOf(reviewIds);
        if (asked.isEmpty()) return asked;
        var context = new HashSet<>(reviews.findIdsReadAsContext(workspaceId, asked));
        if (asked.contains(readerId)) context.add(readerId);
        return context;
    }

    private List<CheckHistoryEntry> history(long workspaceId, List<ReviewCheck> rows, SourceUsePurpose purpose) {
        var read = new Read(workspaceId, rows, purpose);
        return rows.stream().map(read::entry).flatMap(Optional::stream).toList();
    }

    /**
     * One history read. What its rows show is read for all of them at once: their practice versions, work items,
     * reviews, custody and source decisions, problems, quotes, marks and capture times, and why a row no longer holds.
     * Only each work item's current version is read per item, and only for a check whose words may be read. Nothing
     * outlives the read, and the read writes nothing.
     */
    private final class Read {
        private final long workspaceId;
        private final List<ReviewCheck> rows;
        private final Map<Long, PracticeVersionFacts> versionsById;
        private final Map<Long, ItemRef> itemsById;
        private final Map<UUID, Review> reviewsById = new HashMap<>();
        private final Map<UUID, CheckSourceAuthorization.Check> checks;
        private final Map<UUID, List<CheckMarkKind>> activeMarks = new HashMap<>();
        private final CheckContents.Facts facts;
        private final CheckContents.Words words;
        private final Map<Long, ProductItemQuery.CurrentWorkVersion> works = new HashMap<>();
        private @Nullable Map<UUID, Instant> captured;

        Read(long workspaceId, List<ReviewCheck> rows, SourceUsePurpose purpose) {
            this.workspaceId = workspaceId;
            this.rows = rows;
            var listed = rows.stream()
                    .filter(r -> r.getPracticeVersionId() != null && r.getRevision() != null)
                    .toList();
            var versionIds = listed.stream()
                    .map(ReviewCheck::getPracticeVersionId)
                    .filter(Objects::nonNull)
                    .collect(Collectors.toSet());
            versionsById = practices.versions(workspaceId, versionIds);
            itemsById = items.findAll(
                    workspaceId,
                    listed.stream().map(ReviewCheck::getItemId).distinct().toList());
            var reviewIds =
                    listed.stream().map(ReviewCheck::getReviewId).distinct().toList();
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
                    workspaceId, shown.stream().map(ReviewCheck::facts).toList(), purpose);
            var ids = shown.stream().map(ReviewCheck::getId).toList();
            facts = contents.facts(workspaceId, shown);
            if (!ids.isEmpty())
                for (var mark : marks.findByWorkspaceIdAndCheckIdInOrderByCreatedAtDescIdDesc(workspaceId, ids)) {
                    if (mark.getRemovedAt() != null) continue;
                    var kinds = activeMarks.computeIfAbsent(mark.getCheckId(), ignored -> new ArrayList<>());
                    if (!kinds.contains(mark.getKind())) kinds.add(mark.getKind());
                }
            // Only a check whose words may be read shows its problems and what its capture left out.
            var permitted = shown.stream()
                    .filter(check -> {
                        var permission = checks.get(check.getId());
                        return permission != null && permission.permitted();
                    })
                    .toList();
            words = contents.words(workspaceId, permitted);
        }

        Optional<CheckHistoryEntry> entry(ReviewCheck check) {
            var revision = check.getRevision();
            if (revision == null) return Optional.empty();
            var version =
                    PracticeVersionFacts.pinned(versionsById, check.getPracticeId(), check.getPracticeVersionId());
            var item = itemsById.get(check.getItemId());
            var review = reviewsById.get(check.getReviewId());
            var permission = checks.get(check.getId());
            if (version == null || item == null || review == null || permission == null) return Optional.empty();
            var custody = permission.custody();
            boolean permitted = permission.permitted();
            var children = words.problems().getOrDefault(check.getId(), List.of());
            // Only a check whose words may be read has its quotes read.
            var rests = words.quotes().get(check.getId());
            var questions = rests == null
                    ? List.<String>of()
                    : rests.evidence().openQuestions().stream()
                            .map(OpenQuestion::openQuestion)
                            .toList();
            var definition = version.definition();
            var criteria = definition.get("criteria");
            return Optional.of(new CheckHistoryEntry(
                    check.getId(),
                    check.getReviewId(),
                    check.getPracticeId(),
                    version.practiceSlug(),
                    definition.path("name").stringValue(null),
                    version.number(),
                    check.getItemId(),
                    item.kind().value(),
                    revision,
                    check.getAboutAccountId(),
                    check.getOutcome(),
                    facts.severities().get(check.getId()),
                    permitted ? check.getSummary() : null,
                    check.getRecordedAt(),
                    facts.lapsed().get(check.getId()),
                    permitted ? capturedAt(check) : null,
                    permitted ? storedWorkVersion(check) : CheckHistoryEntry.StoredWorkVersion.UNKNOWN,
                    activeMarks.getOrDefault(check.getId(), List.of()),
                    children,
                    questions,
                    words.notRead().get(check.getId()),
                    item,
                    review.getOrigin(),
                    permitted ? check.getExplanation() : null,
                    rests == null ? null : json.valueToTree(rests.evidence()),
                    rests == null || rests.example() == null ? null : json.valueToTree(rests.example()),
                    permitted ? check.getFacts() : null,
                    permitted ? criteria : null,
                    check.getEvidenceVersion(),
                    custody.sourceJobIds(),
                    custody.copiedIdentities(),
                    custody.repositoryIds(),
                    permitted));
        }

        CheckHistoryEntry.StoredWorkVersion storedWorkVersion(ReviewCheck check) {
            // A row removed after the history read found it active is not compared.
            return switch (works.computeIfAbsent(
                    check.getItemId(), itemId -> items.currentWorkVersion(workspaceId, itemId))) {
                case ProductItemQuery.CurrentWorkVersion.Known known ->
                    known.value().equals(check.getRevision())
                            ? CheckHistoryEntry.StoredWorkVersion.SAME
                            : CheckHistoryEntry.StoredWorkVersion.DIFFERENT;
                case ProductItemQuery.CurrentWorkVersion.Unknown.INSTANCE ->
                    CheckHistoryEntry.StoredWorkVersion.UNKNOWN;
                case ProductItemQuery.CurrentWorkVersion.Removed.INSTANCE ->
                    CheckHistoryEntry.StoredWorkVersion.UNKNOWN;
            };
        }

        /** When the review of the check read the work, read at once for every row whose words may be read. */
        @Nullable
        Instant capturedAt(ReviewCheck check) {
            var known = captured;
            if (known == null) {
                known = captureTimes.of(workspaceId, rows, checks);
                captured = known;
            }
            return known.get(check.getId());
        }
    }

    private static void limit(int limit) {
        if (limit < 1 || limit > MAX_LIMIT)
            throw new InvalidInputException("Use a history limit from 1 to " + MAX_LIMIT + ".");
    }
}
