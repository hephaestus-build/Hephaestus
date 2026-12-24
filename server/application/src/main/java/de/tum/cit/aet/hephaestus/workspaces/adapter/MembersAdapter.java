package de.tum.cit.aet.hephaestus.workspaces.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountStandings;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountStandings.Standing;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository.ServingFacts;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceKind;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.ProjectTeamMemberRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Belonging;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Person;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.Space;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingRequest.SpaceState;
import java.util.Collection;
import java.util.HashMap;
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
    private final ProjectTeamMemberRepository teams;
    private final AccountStandings accounts;

    @Override
    @Transactional(readOnly = true)
    public ServingAnswer mayServe(Work work) {
        return answer(work, accounts.standings(accountIds(work)), Set.of(), false);
    }

    /** The locks first, each in its own statement. The facts are read after them, so they hold every earlier change. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public ServingAnswer mayServeHeld(Work work) {
        long workspaceId = work.workspaceId();
        var people = accountIds(work);
        boolean spaceBusy = workspaces.lockStatusForShareOrSkip(workspaceId).isEmpty();
        var standings = new HashMap<>(accounts.tryHoldStandings(people));
        var busy = new HashSet<>(people);
        busy.removeAll(standings.keySet());
        // An account without a lock is changing now, or it does not exist. Only the first one is read here.
        standings.putAll(accounts.standings(busy));
        busy.retainAll(standings.keySet());
        if (!people.isEmpty()) {
            var skipped = new HashSet<>(memberships.findServingAccountIds(workspaceId, people));
            skipped.removeAll(memberships.lockForShareOrSkip(workspaceId, people));
            busy.addAll(skipped);
        }
        if (work.audience() instanceof Team(var asker)
                && asker != null
                && teams.lockStandingForShareOrSkip(workspaceId, asker.teamId(), asker.accountId())
                        .isEmpty()) busy.add(asker.accountId());
        return answer(work, standings, busy, spaceBusy);
    }

    private ServingAnswer answer(Work work, Map<Long, Standing> standings, Set<Long> busy, boolean spaceBusy) {
        return new ServingRequest(
                        space(work.workspaceId(), spaceBusy),
                        audience(work, standings, busy),
                        work.use(),
                        work.requestedAt())
                .answer();
    }

    private Space space(long workspaceId, boolean busy) {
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
                        facts.teamMentorOn(),
                        busy))
                .orElseGet(() -> new Space(WorkspaceKind.TEAM, SpaceState.GONE, false, false, false));
    }

    private ServingRequest.Audience audience(Work work, Map<Long, Standing> standings, Set<Long> busy) {
        return switch (work.audience()) {
            case Nobody _ -> new ServingRequest.Nobody();
            case People(var ids) -> new ServingRequest.People(people(work.workspaceId(), ids, standings, busy));
            case Team(var asker) ->
                new ServingRequest.Team(
                        asker == null
                                ? null
                                : new ServingRequest.TeamMember(
                                        people(work.workspaceId(), List.of(asker.accountId()), standings, busy)
                                                .getFirst(),
                                        inTeam(work.workspaceId(), asker)));
        };
    }

    private List<Person> people(long workspaceId, Collection<Long> ids, Map<Long, Standing> standings, Set<Long> busy) {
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
                            standing == null ? null : standing.aiChoice(),
                            busy.contains(id));
                })
                .toList();
    }

    /**
     * A team keeps no record of a leave: the row goes, and a new join writes a new one. The asker was in the team when
     * they asked, so a row that is younger than the request shows a leave before it was written.
     */
    private Belonging inTeam(long workspaceId, Asker asker) {
        return teams.findStandingJoinedAt(workspaceId, asker.teamId(), asker.accountId())
                .map(joinedAt -> new Belonging(true, joinedAt))
                .orElse(OUTSIDE);
    }

    private static Set<Long> accountIds(Work work) {
        return switch (work.audience()) {
            case Nobody _ -> Set.of();
            case People(var ids) -> ids;
            case Team(var asker) -> asker == null ? Set.of() : Set.of(asker.accountId());
        };
    }
}
