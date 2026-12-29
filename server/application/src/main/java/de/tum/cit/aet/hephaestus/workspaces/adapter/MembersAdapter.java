package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountStandings;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountStandings.Standing;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.ServingFacts;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Belonging;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Person;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Space;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.SpaceState;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class MembersAdapter implements Members {
    private static final Belonging OUTSIDE = new Belonging(false, null);

    private final WorkspaceRepository workspaces;
    private final MembershipRepository memberships;
    private final AccountStandings accounts;

    @Override
    @Transactional(readOnly = true)
    public ServingAnswer mayServe(Work work) {
        return answer(work, accounts.standings(accountIds(work)));
    }

    /** The locks first, each in its own statement. The facts are read after them, so they hold every earlier change. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ServingAnswer mayServeHeld(Work work) {
        var people = accountIds(work);
        boolean busy = skipsWorkspace(work.workspaceId());
        var standings = accounts.tryHoldStandings(people);
        busy |= skipsAccount(people, standings.keySet());
        busy |= skipsMembership(work.workspaceId(), people);
        var answer = answer(work, standings);
        return busy ? new ServingAnswer.Wait(WaitReason.BUSY) : answer;
    }

    /** The last read tells a membership that the lock left out from none. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public WorkspaceLocks.Hold tryHold(long workspaceId, long accountId) {
        if (workspaces.lockStatusForKeyShareOrSkip(workspaceId).isEmpty()) return WorkspaceLocks.Hold.BUSY;
        boolean held =
                !memberships.lockForShareOrSkip(workspaceId, Set.of(accountId)).isEmpty();
        if (!memberships.isCurrentMember(workspaceId, accountId)) return WorkspaceLocks.Hold.INACTIVE;
        return held ? WorkspaceLocks.Hold.ACTIVE : WorkspaceLocks.Hold.BUSY;
    }

    /** A row that a lock leaves out is changing now, or it does not exist. A plain read still finds only the first. */
    private boolean skipsWorkspace(long workspaceId) {
        return workspaces.lockStatusForShareOrSkip(workspaceId).isEmpty()
                && workspaces.findServingFacts(workspaceId).isPresent();
    }

    private boolean skipsAccount(Set<Long> people, Set<Long> held) {
        var skipped = new HashSet<>(people);
        skipped.removeAll(held);
        return !accounts.standings(skipped).isEmpty();
    }

    private boolean skipsMembership(long workspaceId, Set<Long> people) {
        if (people.isEmpty()) return false;
        var skipped = new HashSet<>(memberships.findServingAccountIds(workspaceId, people));
        skipped.removeAll(memberships.lockForShareOrSkip(workspaceId, people));
        return !skipped.isEmpty();
    }

    private ServingAnswer answer(Work work, Map<Long, Standing> standings) {
        return new ServingRequest(space(work.workspaceId()), audience(work, standings), work.use(), work.requestedAt())
                .answer();
    }

    private Space space(long workspaceId) {
        return workspaces
                .findServingFacts(workspaceId)
                .map(facts -> new Space(
                        facts.kind(),
                        switch (facts.status()) {
                            case ACTIVE -> SpaceState.ACTIVE;
                            case SUSPENDED -> facts.closingAt() == null ? SpaceState.PAUSED : SpaceState.CLOSING;
                            case PURGED -> SpaceState.GONE;
                        },
                        facts.practicesOn(),
                        facts.boardReviewsOn()))
                .orElseGet(() -> new Space(WorkspaceKind.TEAM, SpaceState.GONE, false, false));
    }

    private ServingRequest.Audience audience(Work work, Map<Long, Standing> standings) {
        return switch (work.audience()) {
            case Nobody _ -> new ServingRequest.Nobody();
            case People(var ids) -> new ServingRequest.People(people(work.workspaceId(), ids, standings));
            case Board(long askedBy) ->
                new ServingRequest.Board(
                        people(work.workspaceId(), Set.of(askedBy), standings).getFirst());
        };
    }

    private List<Person> people(long workspaceId, Set<Long> ids, Map<Long, Standing> standings) {
        if (ids.isEmpty()) return List.of();
        var rows = memberships.findServingFacts(workspaceId, ids).stream()
                .collect(Collectors.toMap(ServingFacts::accountId, Function.identity()));
        return ids.stream()
                .map(id -> {
                    var row = rows.get(id);
                    var standing = standings.get(id);
                    return new Person(
                            id,
                            standing == null ? Account.Status.DELETED : standing.status(),
                            row == null ? OUTSIDE : new Belonging(row.now(), row.lastLeftAt()),
                            row != null && row.hidden(),
                            standing == null ? null : standing.aiChoice());
                })
                .toList();
    }

    private static Set<Long> accountIds(Work work) {
        return switch (work.audience()) {
            case Nobody _ -> Set.of();
            case Board(long askedBy) -> Set.of(askedBy);
            case People(var ids) -> ids;
        };
    }
}
