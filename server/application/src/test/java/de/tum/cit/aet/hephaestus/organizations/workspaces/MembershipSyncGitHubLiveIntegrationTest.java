package de.tum.cit.aet.hephaestus.organizations.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.AbstractGitHubLiveSyncIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class MembershipSyncGitHubLiveIntegrationTest extends AbstractGitHubLiveSyncIntegrationTest {

    @Autowired
    private GitHubOrganizationSyncService orgSyncService;

    @Autowired
    private OrganizationMembershipRepository organizationMembershipRepository;

    @Test
    void syncsOrganizationMembersFromGitHub() {
        // Sync the HephaestusTest organization (our test GitHub App is installed there)
        var synced = orgSyncService.syncOrganization(workspace.getId(), "HephaestusTest");
        assertThat(synced).as("Organization should be synced from GitHub").isNotNull();
        assertThat(synced.rosterComplete())
                .as("the installation reads every member with the role")
                .isTrue();
        Organization org = synced.organization();
        assertThat(org.getLogin()).isEqualTo("HephaestusTest");

        List<Long> orgMemberUserIds = organizationMembershipRepository.findUserIdsByOrganizationId(org.getId());
        assertThat(orgMemberUserIds)
                .as("organization members should be synced from GitHub")
                .isNotEmpty();

        assertThat(orgMemberUserIds.size()).isGreaterThanOrEqualTo(1);
    }
}
