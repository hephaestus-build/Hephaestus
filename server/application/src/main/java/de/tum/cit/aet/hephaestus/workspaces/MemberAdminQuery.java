package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch.MemberFilter;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.dto.MemberAiChoicesDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO.MemberChoiceDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipReviewSelection;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class MemberAdminQuery {
    private final MembershipRepository memberships;
    private final MembershipService members;
    private final WorkspaceAccessService access;
    private final MembershipReviewSelection selections;
    private final People people;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberAiChoicesDTO aiChoices(long workspaceId) {
        var answers = currentChoices(workspaceId);
        int inHouse = 0;
        int cloud = 0;
        int noAi = 0;
        int unanswered = 0;
        for (var answer : answers.values()) {
            switch (answer.choice()) {
                case IN_HOUSE_ONLY -> inHouse++;
                case CLOUD -> cloud++;
                case NO_AI -> noAi++;
                case null -> unanswered++;
            }
        }
        return new MemberAiChoicesDTO(inHouse, cloud, noAi, unanswered);
    }

    private Map<Long, MemberChoiceDTO> currentChoices(long workspaceId) {
        if (!access.isAdminWithoutElevation()) throw new AccessForbiddenException("Workspace admin access required");
        return choices(memberships.findCurrentAccountIds(workspaceId));
    }

    private Map<Long, MemberChoiceDTO> pageChoices(List<Membership> page) {
        if (!access.isAdminWithoutElevation()) return Map.of();
        return choices(page.stream()
                .filter(member -> member.getLeftAt() == null)
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList());
    }

    private Map<Long, MemberChoiceDTO> choices(Collection<Long> accountIds) {
        return people.findAll(accountIds).values().stream()
                .filter(People.AccountView::active)
                .collect(Collectors.toMap(
                        People.AccountView::id,
                        account -> new MemberChoiceDTO(account.aiChoice(), account.aiChoiceAt())));
    }

    private @Nullable Collection<Long> matchingIds(long workspaceId, @Nullable MemberFilter filter) {
        if (filter == null || filter == MemberFilter.NOT_SIGNED_IN) return null;
        if (filter == MemberFilter.OUTSIDE_REVIEW_SCOPE) {
            var admitted = selections.peopleScopeAdmits(workspaceId, selections.selectableAccountIds(workspaceId));
            return memberships.findCurrentAccountIds(workspaceId).stream()
                    .filter(id -> !admitted.contains(id))
                    .toList();
        }
        var choice = filter == MemberFilter.UNANSWERED ? null : AiChoice.valueOf(filter.name());
        return currentChoices(workspaceId).entrySet().stream()
                .filter(entry -> entry.getValue().choice() == choice)
                .map(Map.Entry::getKey)
                .toList();
    }

    record MemberPage(Page<Membership> page, Map<Long, MemberChoiceDTO> choices) {}

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public MemberPage adminMembers(
            long workspaceId,
            @Nullable String query,
            @Nullable Long teamId,
            boolean activeOnly,
            boolean hiddenOnly,
            boolean formerOnly,
            boolean withoutTeam,
            @Nullable MemberFilter filter,
            @Nullable Long accountId,
            Pageable pageable) {
        var page = members.listMembers(
                workspaceId,
                query,
                teamId,
                activeOnly,
                hiddenOnly,
                formerOnly,
                false,
                withoutTeam,
                filter,
                accountId,
                matchingIds(workspaceId, filter),
                List.of(),
                pageable);
        return new MemberPage(page, pageChoices(page.getContent()));
    }
}
