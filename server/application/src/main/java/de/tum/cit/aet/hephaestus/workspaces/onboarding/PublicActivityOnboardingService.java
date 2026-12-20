package de.tum.cit.aet.hephaestus.workspaces.onboarding;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPublicActivity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@WorkspaceAgnostic("A signed-in visitor can read and answer only their own public-workspace onboarding")
class PublicActivityOnboardingService {
    private final WorkspaceRepository workspaces;
    private final MembershipRepository onboarding;
    private final AccountPublicActivity choice;
    private final PublicActivityPolicy policy;

    @Transactional(readOnly = true)
    public PublicActivityOnboardingController.PublicActivityOnboardingDTO get(long account, String slug) {
        var workspace = requireWorkspace(slug);
        boolean seen = onboarding
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), account)
                .map(Membership::isPublicActivitySeen)
                .orElse(false);
        return new PublicActivityOnboardingController.PublicActivityOnboardingDTO(seen, choice.visible(account));
    }

    @Transactional
    public PublicActivityOnboardingController.PublicActivityOnboardingDTO answer(
            long account, String slug, boolean visible) {
        var selected = requireWorkspace(slug);
        // The workspace lock serializes first answers with the existing onboarding writer.
        var workspace = workspaces.findByIdForUpdate(selected.getId()).orElseThrow();
        var row = onboarding
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), account)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.FORBIDDEN, "Join this workspace before you save its onboarding" + " choices."));
        choice.setVisible(account, visible);
        row.setPublicActivitySeen(true);
        onboarding.save(row);
        return new PublicActivityOnboardingController.PublicActivityOnboardingDTO(true, visible);
    }

    private Workspace requireWorkspace(String slug) {
        var workspace = workspaces.findPublicActivityWorkspace(slug);
        if (!policy.allowed() || workspace.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "This public activity page is not available.");
        }
        return workspace.get();
    }
}
