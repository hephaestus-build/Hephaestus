package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

/** Memberships as the Members page and the {@code list_members} tool give them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipViews {
    private final MembershipService memberships;
    private final AccountReferenceService accounts;
    private final MembershipReviewSelection selections;
    private final MemberReviewScope memberScope;

    /** The members who are here now and whom the workspace does not hide, by account ID. */
    public Map<Long, AccountRefDTO> shown(long workspaceId) {
        return accounts.references(workspaceId, memberships.directoryAccountIds(workspaceId));
    }

    /** The accounts that no list of this workspace may show, also of people who left or never joined. */
    public Set<Long> hidden(long workspaceId) {
        return memberships.hiddenAccountIds(workspaceId);
    }

    public record Managed(ManagedMembership membership, AccountRefDTO account) {}

    /** Everybody whom the workspace stores, also who left and who only was hidden. For admins. */
    public List<Managed> managed(long workspaceId) {
        var stored = memberships.managed(workspaceId);
        var references = accounts.references(
                workspaceId, stored.stream().map(ManagedMembership::accountId).toList());
        // An account that was deleted after the first read is no longer somebody to manage.
        return stored.stream()
                .filter(row -> references.containsKey(row.accountId()))
                .map(row -> new Managed(row, Objects.requireNonNull(references.get(row.accountId()))))
                .toList();
    }

    public Page<WorkspaceMembershipDTO> page(long workspaceId, Page<Membership> page) {
        var accountIds = page.getContent().stream()
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList();
        var references = accounts.references(workspaceId, accountIds);
        var selectable = selections.selectableAccountIds(workspaceId, accountIds);
        var inScope = memberScope.admittedAccountIds(workspaceId, selectable);
        return page.map(member -> view(
                member,
                member.getRole(),
                Objects.requireNonNull(references.get(member.getAccountId())),
                selectable.contains(member.getAccountId()),
                inScope.contains(member.getAccountId())));
    }

    WorkspaceMembershipDTO one(long workspaceId, Membership member, WorkspaceRole role) {
        long accountId = Objects.requireNonNull(member.getAccountId());
        var selectable = selections.selectableAccountIds(workspaceId, Set.of(accountId));
        return view(
                member,
                role,
                accounts.reference(workspaceId, accountId),
                selectable.contains(accountId),
                memberScope.admittedAccountIds(workspaceId, selectable).contains(accountId));
    }

    private static WorkspaceMembershipDTO view(
            Membership member, WorkspaceRole role, AccountRefDTO account, boolean eligible, boolean inScope) {
        return new WorkspaceMembershipDTO(
                account,
                role,
                member.getRoleSource(),
                Objects.requireNonNull(member.getJoinedAt()),
                member.getLeftAt(),
                member.isHidden(),
                eligible,
                inScope);
    }
}
