package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ConnectedProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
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
    private final ConnectedProvider connections;
    private final IdentityProviderLookup providers;
    private final Removals removals;

    @Override
    @Transactional(readOnly = true)
    public Set<Long> eligibleAccountIds(long workspaceId) {
        return reviewable(workspaceId, List.of(), true, false, true);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> eligibleAccountIds(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : reviewable(workspaceId, accountIds, false, false, true);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> selectableAccountIds(long workspaceId) {
        return reviewable(workspaceId, List.of(), true, true, true);
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> selectableAccountIds(long workspaceId, Collection<Long> accountIds) {
        return accountIds.isEmpty() ? Set.of() : reviewable(workspaceId, accountIds, false, true, true);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean unlinked(long workspaceId, long accountId) {
        var member = List.of(accountId);
        return !reviewable(workspaceId, member, false, true, false).isEmpty()
                && reviewable(workspaceId, member, false, true, true).isEmpty();
    }

    private Set<Long> reviewable(
            long workspaceId, Collection<Long> accountIds, boolean allAccounts, boolean anyAiChoice, boolean linked) {
        var sources = connections.activeSources(workspaceId);
        var serverIds = sources.stream()
                .flatMap(source -> providers.findId(source.kind().scmProviderType(), source.serverUrl()).stream())
                .collect(Collectors.toSet());
        var found = memberships.findEligibleAccountIds(
                workspaceId, accountIds, allAccounts, anyAiChoice, !linked || sources.isEmpty(), serverIds);
        var suppressed = removals.removedAccounts(found);
        return found.stream().filter(id -> !suppressed.contains(id)).collect(Collectors.toUnmodifiableSet());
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
