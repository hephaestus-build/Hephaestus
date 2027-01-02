package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkCheckDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChecks;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.OpenEvidence.Snapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewKind;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.ErrorResponseException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class ActivityCheckAdapter implements ActivityOutcomes, WorkChecks {
    private final CurrentDeveloperLookup developer;
    private final StandingWorkspaceAccess access;
    private final CheckRepository checks;
    private final CheckReaders readers;
    private final Snapshot snapshot;
    private final ReviewPracticeQueries practices;
    private final CheckVisibilityPolicy visibility;
    private final WorkspaceAccessService roles;
    private final WorkspaceAdminAssurance assurance;
    private final ReviewRepository reviews;
    private final WorkReadAccess history;
    private final ProductReferenceQuery references;

    private record Group(List<ReviewCheck> checks, @Nullable ReviewedPersonDTO person) {}

    @Override
    public Map<Long, ActivityOutcomeDTO> forReader(long workspaceId, long readerAccountId, Collection<Long> itemIds) {
        var outcomes = new HashMap<Long, ActivityOutcomeDTO>();
        admitted(workspaceId, readerAccountId, itemIds)
                .forEach((item, group) -> outcomes.put(item, outcome(group, readerAccountId)));
        return Map.copyOf(outcomes);
    }

    @Override
    public Optional<Review> forItem(long workspaceId, long accountId, long itemId) {
        var visible = admitted(workspaceId, accountId, List.of(itemId)).get(itemId);
        if (visible == null) return Optional.empty();
        if (visible.person() != null) return Optional.of(new Review(outcome(visible, accountId), List.of()));
        var group = visible.checks();
        var versionIds = group.stream()
                .map(row -> Objects.requireNonNull(row.getPracticeVersionId()))
                .collect(Collectors.toSet());
        var versions = snapshot.read(() -> practices.versions(workspaceId, versionIds));
        var details = new ArrayList<WorkCheckDTO>();
        for (var row : group) {
            var pin = PracticeVersionFacts.pinned(versions, row.getPracticeId(), row.getPracticeVersionId());
            if (pin == null || pin.workspaceId() != workspaceId) return Optional.empty();
            details.add(new WorkCheckDTO(
                    row.getId(),
                    Objects.requireNonNullElse(pin.name(), pin.practiceSlug()),
                    row.getOutcome().name(),
                    row.getExplanation()));
        }
        return Optional.of(new Review(outcome(visible, accountId), List.copyOf(details)));
    }

    private Map<Long, Group> admitted(long workspaceId, long reader, Collection<Long> itemIds) {
        if (itemIds.isEmpty()
                || !developer.currentDeveloperId().equals(Optional.of(reader))
                || !access.isMember(workspaceId, reader)) return Map.of();
        var visible = new HashMap<Long, Group>();
        var candidates = new LinkedHashSet<>(itemIds);
        if (roles.isAdminWithoutElevation() && access.mayAdminister(workspaceId, reader)) {
            try {
                assurance.require(false);
            } catch (ErrorResponseException denied) {
                if (denied.getStatusCode().value() != 403) throw denied;
                return Map.of();
            }
            snapshot.read(() -> {
                var staff = checks.latestStaffActivityChecks(workspaceId, reader, itemIds);
                // A withheld review of another member cannot fall back to what the administrator reads as a member.
                if (!staff.isEmpty()) {
                    visible.putAll(staff(workspaceId, reader, candidates, staff));
                    staff.forEach(row -> candidates.remove(row.getItemId()));
                }
                return visible;
            });
        }
        if (candidates.isEmpty()) return visible;
        var readable = readers.onItems(workspaceId, reader, candidates).values().stream()
                .flatMap(List::stream)
                .toList();
        if (readable.isEmpty()) return visible;
        snapshot.read(() -> groups(workspaceId, readable, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .forEach((item, group) -> visible.put(item, new Group(group, null)));
        return visible;
    }

    private Map<Long, Group> staff(long ws, long reader, Collection<Long> items, List<ReviewCheck> rows) {
        var groups = groups(ws, rows, SourceUsePurpose.OPERATOR_EVIDENCE_REVIEW);
        if (groups.isEmpty()) return Map.of();
        var ids = groups.values().stream()
                .map(group -> group.getFirst().getReviewId())
                .collect(Collectors.toSet());
        var allowed = reviews.findByWorkspaceIdAndIdIn(ws, ids).stream()
                .filter(review -> review.getWorkspaceId() == ws
                        && items.contains(review.getItemId())
                        && review.getKind() == ReviewKind.ITEM
                        && review.getStatus() == ReviewStatus.COMPLETE
                        && review.getAudience() == ReviewAudience.OPERATIONAL
                        && history.permitsInHistory(review, reader))
                .collect(Collectors.toMap(review -> review.getId(), review -> review.getItemId()));
        var people = references.developers(
                ws,
                groups.values().stream()
                        .map(group -> group.getFirst().getAboutAccountId())
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        var visible = new HashMap<Long, Group>();
        groups.forEach((item, group) -> {
            var row = group.getFirst();
            var subject = row.getAboutAccountId();
            if (subject == null || subject == reader || !item.equals(allowed.get(row.getReviewId()))) return;
            if (!group.stream().allMatch(other -> subject.equals(other.getAboutAccountId()))) return;
            var person = people.get(subject);
            if (person == null
                    || person.displayName() == null
                    || person.displayName().isBlank()) return;
            visible.put(item, new Group(group, new ReviewedPersonDTO(person.accountId(), person.displayName())));
        });
        return visible;
    }

    private Map<Long, List<ReviewCheck>> groups(long workspaceId, List<ReviewCheck> rows, SourceUsePurpose purpose) {
        var admitted = visibility.permitsShown(
                workspaceId, rows.stream().map(ReviewCheck::facts).toList(), purpose);
        var byItem = rows.stream().collect(Collectors.groupingBy(ReviewCheck::getItemId));
        // A partial count would suggest the review found less than it did.
        byItem.values().removeIf(group -> {
            var first = group.getFirst();
            return !group.stream()
                    .allMatch(row -> row.getWorkspaceId() == workspaceId
                            && row.getReviewId().equals(first.getReviewId())
                            && row.isAdmissibleProof()
                            && admitted.contains(row.getId()));
        });
        byItem.values()
                .forEach(group -> group.sort(
                        Comparator.comparing(ReviewCheck::getRecordedAt).thenComparing(ReviewCheck::getId)));
        return byItem;
    }

    private static ActivityOutcomeDTO outcome(Group visible, long reader) {
        var group = visible.checks();
        return new ActivityOutcomeDTO(
                group.getFirst().getReviewId(),
                group.getLast().getRecordedAt(),
                visible.person() == null
                        ? group.stream().map(ReviewCheck::getId).toList()
                        : List.of(),
                visible.person() == null
                        ? group.stream()
                                .filter(row -> CheckRule.isAbout(row, reader))
                                .map(ReviewCheck::getId)
                                .toList()
                        : List.of(),
                group.stream()
                        .collect(
                                Collectors.groupingBy(row -> row.getOutcome().name(), Collectors.summingInt(row -> 1))),
                visible.person());
    }
}
