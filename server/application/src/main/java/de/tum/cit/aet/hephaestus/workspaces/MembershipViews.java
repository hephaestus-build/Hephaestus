package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO.MemberChoiceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    private final MembershipReviewSelection selections;
    private final MemberReviewScope memberScope;

    public Page<WorkspaceMembershipDTO> page(long workspaceId, Page<Membership> page) {
        return page(workspaceId, page, Map.of());
    }

    Page<WorkspaceMembershipDTO> page(long workspaceId, Page<Membership> page, Map<Long, MemberChoiceDTO> choices) {
        var accountIds = page.getContent().stream()
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList();
        var references = accounts.references(workspaceId, accountIds);
        var selectable = selections.selectableAccountIds(workspaceId, accountIds);
        var inScope = memberScope.admittedAccountIds(workspaceId, selectable);
        var answered = memberships.publicActivityAnswered(workspaceId, page.getContent());
        return page.map(member -> view(
                member,
                member.getRole(),
                Objects.requireNonNull(references.get(member.getAccountId())),
                selectable.contains(member.getAccountId()),
                inScope.contains(member.getAccountId()),
                answered.get(Objects.requireNonNull(member.getAccountId())),
                choices.get(member.getAccountId())));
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
                memberships.publicActivityAnswered(workspaceId, List.of(member)).get(accountId),
                null);
    }

    private static WorkspaceMembershipDTO view(
            Membership member,
            WorkspaceRole role,
            AccountRefDTO account,
            boolean eligible,
            boolean inScope,
            @Nullable Boolean publicActivityAnswered,
            @Nullable MemberChoiceDTO choice) {
        return new WorkspaceMembershipDTO(
                account,
                role,
                role != member.getRole(),
                member.getRoleSource(),
                member.getJoinedAt(),
                member.getLeftAt(),
                member.isHidden(),
                eligible,
                inScope,
                publicActivityAnswered,
                choice);
    }
}
