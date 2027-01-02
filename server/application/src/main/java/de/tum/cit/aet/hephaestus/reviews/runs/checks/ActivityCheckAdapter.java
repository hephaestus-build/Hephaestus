package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.accounts.signin.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkChecks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CurrentDeveloperLookup;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.RunCheckCustody;
import de.tum.cit.aet.hephaestus.reviews.runs.WorkReadAccess;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ActivityAnswerRepository.Answer;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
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
    private final ActivityAnswerRepository checks;
    private final CheckReaders readers;
    private final RunCheckCustody custody;
    private final CheckSourceAuthorization sources;
    private final WorkspaceAccessService roles;
    private final WorkspaceAdminAssurance assurance;
    private final ReviewRepository reviews;
    private final WorkReadAccess history;
    private final ProductReferenceQuery references;

    private record Group(List<Answer> checks, @Nullable ReviewedPersonDTO person) {}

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
        return Optional.of(new Review(
                outcome(visible, accountId),
                visible.checks().stream().map(Answer::check).toList()));
    }

    private Map<Long, Group> admitted(long workspace, long reader, Collection<Long> itemIds) {
        if (itemIds.isEmpty()
                || !developer.currentDeveloperId().equals(Optional.of(reader))
                || !access.isMember(workspace, reader)) return Map.of();
        boolean admin = roles.isAdminWithoutElevation() && access.mayAdminister(workspace, reader);
        if (admin) {
            try {
                assurance.require(false);
            } catch (ErrorResponseException denied) {
                if (denied.getStatusCode().value() != 403) throw denied;
                return Map.of();
            }
        }
        var items = Set.copyOf(itemIds);
        return readers.withQuotes(workspace, reader, open -> {
            if (!access.isMember(workspace, reader) || (admin && !access.mayAdminister(workspace, reader)))
                return Map.of();
            var rows = checks.latest(workspace, reader, items, admin);
            return groups(workspace, reader, items, admin, open, rows);
        });
    }

    private static boolean visibleTo(Answer row, long reader, boolean admin, Set<Long> people) {
        if (!row.staff()) return row.people().isEmpty() || row.people().contains(reader);
        return admin && people.size() == 1 && !people.contains(reader) && people.equals(row.people());
    }

    private Map<Long, Group> groups(
            long workspace, long reader, Set<Long> items, boolean admin, QuoteAccess open, List<Answer> rows) {
        var opened =
                rows.stream().map(Answer::item).distinct().filter(open::mayOpen).collect(Collectors.toSet());
        var proof = rows.stream()
                .flatMap(row -> row.proof().stream())
                .distinct()
                .filter(source -> open.mayQuote(source.item(), source.connection()))
                .collect(Collectors.toSet());
        var groups = rows.stream().collect(Collectors.groupingBy(Answer::item));
        // A partial count would suggest the review found less than it did.
        groups.entrySet().removeIf(entry -> {
            var first = entry.getValue().getFirst();
            return !items.contains(entry.getKey())
                    || !entry.getValue().stream()
                            .allMatch(row -> row.workspace() == workspace
                                    && row.review().equals(first.review())
                                    && row.staff() == first.staff()
                                    && row.supported()
                                    && row.run() != null
                                    && opened.contains(row.item())
                                    && proof.containsAll(row.proof())
                                    && visibleTo(row, reader, admin, first.people()));
        });
        if (groups.isEmpty()) return Map.of();
        var ids =
                groups.values().stream().map(group -> group.getFirst().review()).collect(Collectors.toSet());
        var allowed = reviews.findByWorkspaceIdAndIdIn(workspace, ids).stream()
                .filter(review -> review.getWorkspaceId() == workspace
                        && review.getKind() == ReviewKind.ITEM
                        && review.getStatus() == ReviewStatus.COMPLETE
                        && review.getAudience() != ReviewAudience.BOARD
                        && history.permitsInHistory(review, reader))
                .collect(Collectors.toMap(review -> review.getId(), Function.identity()));
        groups.values().removeIf(group -> {
            var first = group.getFirst();
            var review = allowed.get(first.review());
            return review == null
                    || review.getItemId() != first.item()
                    || (first.staff() && review.getAudience() != ReviewAudience.OPERATIONAL);
        });
        if (groups.isEmpty()) return Map.of();
        var answers = groups.values().stream().flatMap(List::stream).toList();
        var runs = answers.stream()
                .collect(Collectors.toMap(
                        row -> Objects.requireNonNull(row.run()),
                        row -> Objects.requireNonNull(allowed.get(row.review())),
                        (a, b) -> a));
        var receipts = custody.answerAccounts(workspace, reader, runs);
        var admitted = sources.permitsAnswers(workspace, answers, receipts);
        groups.values()
                .removeIf(group -> !group.stream()
                        .allMatch(row -> admitted.contains(row.check().checkId())));
        var people = references.developers(
                workspace,
                groups.values().stream()
                        .map(List::getFirst)
                        .filter(Answer::staff)
                        .flatMap(row -> row.people().stream())
                        .collect(Collectors.toSet()));
        var visible = new HashMap<Long, Group>();
        groups.forEach((item, group) -> {
            var first = group.getFirst();
            if (!first.staff()) {
                visible.put(item, new Group(group, null));
                return;
            }
            var person = people.get(first.people().iterator().next());
            if (person == null
                    || person.displayName() == null
                    || person.displayName().isBlank()) return;
            visible.put(item, new Group(group, new ReviewedPersonDTO(person.accountId(), person.displayName())));
        });
        return visible;
    }

    private static ActivityOutcomeDTO outcome(Group visible, long reader) {
        var group = visible.checks();
        return new ActivityOutcomeDTO(
                group.getFirst().review(),
                group.getLast().recordedAt(),
                visible.person() == null
                        ? group.stream().map(row -> row.check().checkId()).toList()
                        : List.of(),
                visible.person() == null
                        ? group.stream()
                                .filter(row -> row.people().contains(reader))
                                .map(row -> row.check().checkId())
                                .toList()
                        : List.of(),
                group.stream()
                        .map(Answer::check)
                        .collect(Collectors.groupingBy(
                                check -> check.interpretation() == null ? check.status() : check.interpretation(),
                                Collectors.summingInt(_ -> 1))),
                visible.person());
    }
}
