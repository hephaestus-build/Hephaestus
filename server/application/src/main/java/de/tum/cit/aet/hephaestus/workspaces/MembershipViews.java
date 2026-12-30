package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPublicActivity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.DirectoryAccountDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.PublicActivityAnswer;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Component;

/** Memberships as the Members page and the {@code list_members} tool give them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class MembershipViews {
    private final MembershipService memberships;
    private final AccountReferenceService accounts;
    private final AccountPublicActivity publicActivityChoices;
    private final MembershipReviewSelection selections;
    private final MemberReviewScope memberScope;

    public List<DirectoryAccountDTO> directory(long workspaceId) {
        var ids = memberships.directoryAccountIds(workspaceId);
        return accounts.references(workspaceId, ids).values().stream()
                .filter(account ->
                        account.displayName() != null || !account.identities().isEmpty())
                .map(account -> new DirectoryAccountDTO(
                        account.id(),
                        account.displayName(),
                        account.avatarUrl(),
                        account.identities().stream()
                                .map(ProviderIdentityRefDTO::reference)
                                .toList()))
                .toList();
    }

    public Page<WorkspaceMembershipDTO> page(long workspaceId, Page<Membership> page) {
        var accountIds = page.getContent().stream()
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList();
        var references = accounts.references(workspaceId, accountIds);
        var selectable = selections.selectableAccountIds(workspaceId, accountIds);
        var inScope = memberScope.admittedAccountIds(workspaceId, selectable);
        var publicActivity = publicActivity(workspaceId, page.getContent());
        return page.map(member -> view(
                member,
                member.getRole(),
                Objects.requireNonNull(references.get(member.getAccountId())),
                selectable.contains(member.getAccountId()),
                inScope.contains(member.getAccountId()),
                publicActivity.get(Objects.requireNonNull(member.getAccountId()))));
    }

    WorkspaceMembershipDTO one(long workspaceId, Membership member, WorkspaceRole role) {
        long accountId = Objects.requireNonNull(member.getAccountId());
        var selectable = selections.selectableAccountIds(workspaceId, Set.of(accountId));
        return view(
                member,
                role,
                accounts.reference(workspaceId, accountId),
                selectable.contains(accountId),
                memberScope.admittedAccountIds(workspaceId, selectable).contains(accountId),
                publicActivity(workspaceId, List.of(member)).get(accountId));
    }

    private Map<Long, PublicActivityAnswer> publicActivity(long workspaceId, List<Membership> members) {
        var answered = memberships.publicActivityAnswered(workspaceId, members);
        var shown = publicActivityChoices.visibleAmong(answered.keySet());
        return answered.entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey,
                        member -> !member.getValue()
                                ? PublicActivityAnswer.NOT_ANSWERED
                                : shown.contains(member.getKey())
                                        ? PublicActivityAnswer.SHOWN
                                        : PublicActivityAnswer.HIDDEN));
    }

    private static WorkspaceMembershipDTO view(
            Membership member,
            WorkspaceRole role,
            AccountRefDTO account,
            boolean eligible,
            boolean inScope,
            @Nullable PublicActivityAnswer publicActivity) {
        return new WorkspaceMembershipDTO(
                account,
                role,
                member.getRoleSource(),
                member.getJoinedAt(),
                member.getLeftAt(),
                member.isHidden(),
                eligible,
                inScope,
                publicActivity);
    }
}
