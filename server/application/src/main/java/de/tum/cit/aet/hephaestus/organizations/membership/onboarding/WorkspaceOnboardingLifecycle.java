package de.tum.cit.aet.hephaestus.organizations.membership.onboarding;

import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspacePurgeContributor;
import lombok.RequiredArgsConstructor;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

@Component
@Order(Ordered.LOWEST_PRECEDENCE)
@RequiredArgsConstructor
public class WorkspaceOnboardingLifecycle implements WorkspacePurgeContributor {
    private final WorkspaceOnboardingSettingsRepository settings;
    private final MembershipRepository members;

    public void eraseAccount(long accountId) {
        members.deleteByAccountId(accountId);
    }

    @Override
    public void deleteWorkspaceData(Long workspaceId) {
        settings.deleteByWorkspaceId(workspaceId);
    }
}
