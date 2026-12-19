package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.integration.scm.github.installation.adoption.GitHubInstallationAccountKind;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceSlugConflictException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class WorkspaceSlugRenameIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private WorkspaceSlugHistoryRepository workspaceSlugHistoryRepository;

    @Autowired
    private ConnectionService connectionService;

    @Autowired
    private OrganizationService organizationService;

    @Test
    @WithAdminUser
    void shouldPreserveValidDnsLabelWhenWorkspaceIsCreated() {
        var owner = persistUser("dns-label-owner");
        var workspace = createWorkspace("a-b", "DNS label", "dns-label", AccountType.ORG, owner);
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getWorkspaceSlug())
                .isEqualTo("a-b");
    }

    @Test
    @WithAdminUser
    void shouldRedirectToCurrentSlugWithQueryWhenHistoryIncludesMultipleRenames() {
        User owner = persistUser("chain-owner");
        Workspace workspace = createWorkspace("chain-first", "Chain", "chain", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        workspaceService.renameSlug(workspace.getId(), "chain-second");
        workspaceService.renameSlug(workspace.getId(), "chain-current");
        webTestClient
                .get()
                .uri("/workspaces/chain-first?range=1y")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PERMANENT_REDIRECT)
                .expectHeader()
                .valueEquals("Location", "/api/workspaces/chain-current?range=1y")
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRedirectLegacyInvalidSlugWhenItWasMigrated() {
        User owner = persistUser("migrated-slug-owner");
        Workspace workspace = createWorkspace("migrated-current", "Migrated", "migrated", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        var history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug("legacy--name");
        history.setNewSlug(workspace.getWorkspaceSlug());
        history.setChangedAt(Instant.now().minus(365, ChronoUnit.DAYS));
        workspaceSlugHistoryRepository.save(history);
        webTestClient
                .get()
                .uri("/workspaces/legacy--name")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PERMANENT_REDIRECT)
                .expectHeader()
                .valueEquals("Location", "/api/workspaces/migrated-current")
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void ownerCanRenameSlugAndHistoryIsStored() {
        User owner = persistUser("slug-owner");
        Workspace workspace = createWorkspace("old-slug", "Old", "old", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        Workspace updated = workspaceService.renameSlug(workspace.getId(), "new-slug");

        Workspace persisted = workspaceRepository.findById(workspace.getId()).orElseThrow();

        assertThat(updated.getWorkspaceSlug()).isEqualTo("new-slug");
        assertThat(persisted.getWorkspaceSlug()).isEqualTo("new-slug");

        List<WorkspaceSlugHistory> history =
                workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(persisted);
        assertThat(history).hasSize(1);
        assertThat(history.getFirst().getOldSlug()).isEqualTo("old-slug");
        assertThat(history.getFirst().getNewSlug()).isEqualTo("new-slug");
    }

    @Test
    @WithAdminUser
    void shouldKeepAllHistoryWhenWorkspaceIsRenamedMoreThanFiveTimes() {
        User owner = persistUser("slug-prune-owner");
        Workspace workspace = createWorkspace("slug-0", "Slug", "slug", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        for (int i = 1; i <= 6; i++) {
            workspaceService.renameSlug(workspace.getId(), "slug-" + i);
        }

        Workspace persisted = workspaceRepository.findById(workspace.getId()).orElseThrow();
        List<WorkspaceSlugHistory> history =
                workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(persisted);

        assertThat(history).hasSize(6);
        assertThat(history.getFirst().getNewSlug()).isEqualTo("slug-6");
        assertThat(history.getLast().getOldSlug()).isEqualTo("slug-0");
    }

    @Test
    @WithAdminUser
    void shouldRejectRenameWhenSlugIsInAnotherWorkspaceHistory() {
        User ownerA = persistUser("owner-a");
        User ownerB = persistUser("owner-b");

        Workspace workspaceA = createWorkspace("alpha", "Alpha", "alpha", AccountType.ORG, ownerA);
        Workspace workspaceB = createWorkspace("beta", "Beta", "beta", AccountType.ORG, ownerB);

        ensureOwnerMembership(workspaceA);
        ensureOwnerMembership(workspaceB);

        // Create history entry in workspace B using service to ensure redirect records
        workspaceService.renameSlug(workspaceB.getId(), "beta-renamed");

        assertThatThrownBy(() -> workspaceService.renameSlug(workspaceA.getId(), "beta"))
                .isInstanceOf(WorkspaceSlugConflictException.class);
    }

    @Test
    @WithAdminUser
    void creatingWorkspaceCollidingWithHistoryIsRejected() {
        User ownerA = persistUser("owner-a-history");
        persistUser("owner-b-history");

        Workspace workspaceA = createWorkspace("history-alpha", "Alpha", "alpha", AccountType.ORG, ownerA);
        ensureOwnerMembership(workspaceA);

        // Rename to create history entry for the old slug
        workspaceService.renameSlug(workspaceA.getId(), "history-alpha-renamed");

        CreateWorkspaceRequestDTO request = new CreateWorkspaceRequestDTO(
                "history-alpha",
                "Beta",
                "beta-account",
                AccountType.ORG,
                IntegrationKind.GITHUB,
                "ghp_dummy_token_for_test",
                null,
                null,
                null);

        webTestClient
                .post()
                .uri("/workspaces")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void installationCreationCollidingWithHistoryFailsFast() {
        User owner = persistUser("install-owner");
        User installationAccount = persistUser("install-alpha");
        Workspace workspace = createWorkspace("install-alpha", "Alpha", "alpha", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        workspaceService.renameSlug(workspace.getId(), "install-alpha-renamed");

        Workspace created = installationProvisioning.createOrUpdateFromInstallation(
                999L,
                installationAccount.getNativeId(),
                "install-alpha",
                GitHubInstallationAccountKind.USER,
                null,
                RepositorySelection.ALL);

        assertThat(created).as("workspace should be created with fallback slug").isNotNull();
        assertThat(created.getWorkspaceSlug()).isNotEqualTo("install-alpha");
        assertThat(created.getWorkspaceSlug()).startsWith("install-alpha".substring(0, 3));
        // provider mode lives on the Connection registry now, not on Workspace.
        assertThat(connectionService.findActiveGitHubAppConfig(created.getId()))
                .as("GitHub App Connection should be active after createOrUpdateFromInstallation")
                .isPresent();
    }

    @Test
    @WithAdminUser
    void installationWithTheSameOrganizationIdentityPreservesTheWorkspaceAndSlug() {
        User existingOwner = persistUser("existing-owner");
        Workspace existing = createWorkspace("collision", "Collision", "collision", AccountType.ORG, existingOwner);
        ensureOwnerMembership(existing);
        existing.setOrganizationId(organizationService
                .upsertIdentity(
                        1112L,
                        "collision",
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .getId());
        workspaceRepository.saveAndFlush(existing);

        Workspace linked = installationProvisioning.createOrUpdateFromInstallation(
                1111L, 1112L, "collision", GitHubInstallationAccountKind.ORGANIZATION, null, RepositorySelection.ALL);

        assertThat(linked).isNotNull();
        assertThat(linked.getId()).isEqualTo(existing.getId());
        assertThat(linked.getWorkspaceSlug()).isEqualTo("collision");
        assertThat(workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(existing))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRejectReuseWhenHistoryIsOld() {
        User owner = persistUser("expired-owner");
        Workspace workspace = createWorkspace("ttl-old", "Old", "old", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        workspaceService.renameSlug(workspace.getId(), "ttl-new");

        WorkspaceSlugHistory history = workspaceSlugHistoryRepository
                .findFirstByOldSlugOrderByChangedAtDesc("ttl-old")
                .orElseThrow();
        history.setChangedAt(Instant.now().minus(365, ChronoUnit.DAYS));
        workspaceSlugHistoryRepository.save(history);

        assertThatThrownBy(() -> workspaceService.renameSlug(workspace.getId(), "ttl-old"))
                .isInstanceOf(WorkspaceSlugConflictException.class);
    }
}
