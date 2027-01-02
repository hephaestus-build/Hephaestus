package de.tum.cit.aet.hephaestus.reviews.triggers;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipReviewSelection;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.reviews.requests.ReviewSettingsRepository;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemberReviewScopeAdapter implements MemberReviewScope {
    private final ReviewSettingsRepository settings;
    private final MembershipReviewSelection selections;

    @Override
    public Set<Long> admittedAccountIds(long workspaceId, Set<Long> accountIds) {
        if (accountIds.isEmpty()) return Set.of();
        var people = settings.modes(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId))
                .people();
        var selected =
                people == ReviewScopeMode.ALL ? Set.<Long>of() : Set.copyOf(selections.selectedAccountIds(workspaceId));
        return accountIds.stream()
                .filter(id -> WorkspaceReviewScope.admitsPerson(people, selected.contains(id)))
                .collect(Collectors.toUnmodifiableSet());
    }
}
