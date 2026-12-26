package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewScopeModes;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Capture reads review eligibility and selection without the server-only roster bean. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipReviewSelectionService implements MembershipReviewSelection {
    private final MembershipRepository memberships;
    private final ReviewScopeModes scope;
    private final WorkspaceActorSelector actors;
    private final Removals removals;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> eligibleAccountIds(long workspaceId) {
        return reviewable(workspaceId, List.of(), true, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> eligibleAccountIds(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : reviewable(workspaceId, accountIds, false, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> selectableAccountIds(long workspaceId) {
        return reviewable(workspaceId, List.of(), true, true);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> selectableAccountIds(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : reviewable(workspaceId, accountIds, false, true);
    }

    private Set<Long> reviewable(
            long workspaceId, Collection<Long> accountIds, boolean allAccounts, boolean anyAiChoice) {
        var found = memberships.findEligibleAccountIds(
                workspaceId,
                accountIds,
                allAccounts,
                anyAiChoice,
                actors.connectedProviderId(workspaceId).orElse(null));
        var suppressed = removals.removedAccounts(found);
        return found.stream().filter(id -> !suppressed.contains(id)).collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> peopleScopeAdmits(long workspaceId, Set<Long> accountIds) {
        if (accountIds.isEmpty()) return Set.of();
        var people = scope.modes(workspaceId)
                .map(ReviewScopeModes.Modes::people)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        var selected = people == ReviewScopeMode.ALL
                ? Set.<Long>of()
                : Set.copyOf(memberships.findSelectedAccountIds(workspaceId));
        return accountIds.stream()
                .filter(id -> WorkspaceReviewScope.admitsPerson(people, selected.contains(id)))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Long> selectedAccountIds(long workspaceId) {
        return memberships.findSelectedAccountIds(workspaceId);
    }

    @Override
    @Transactional
    public void replaceSelection(long workspaceId, Collection<Long> accountIds) {
        var selected = Set.copyOf(accountIds);
        memberships
                .findReviewSelectionMembers(workspaceId, selected)
                .forEach(member -> member.setReviewSelected(selected.contains(member.getAccountId())));
    }
}
