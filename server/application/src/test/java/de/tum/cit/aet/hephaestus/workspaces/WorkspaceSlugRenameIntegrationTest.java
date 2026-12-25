package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnections;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.dto.CreateWorkspaceRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceSlugConflictException;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudget;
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
    private SourceConnections sources;

    @Autowired
    private OrganizationService organizationService;

    @Test
    @WithAdminUser
    void shouldPreserveValidDnsLabelWhenWorkspaceIsCreated() {
        String label = Unique.slug("a-b");
        var workspace = workspaceRepository.saveAndFlush(
                Workspace.create(label, "DNS label", "dns-label", AccountType.ORG, NewWorkspaceBudget.NOT_SET));
        assertThat(workspaceRepository.findById(workspace.getId()).orElseThrow().getWorkspaceSlug())
                .isEqualTo(label);
    }

    @Test
    @WithAdminUser
    void shouldRedirectToCurrentSlugWithQueryWhenHistoryIncludesMultipleRenames() {
        User owner = persistUser("chain-owner");
        Workspace workspace = createWorkspace("chain-first", "Chain", "chain", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        String current = Unique.slug("chain-current");
        workspaceService.renameSlug(workspace.getId(), Unique.slug("chain-second"));
        workspaceService.renameSlug(workspace.getId(), current);
        webTestClient
                .get()
                .uri("/workspaces/{slug}?range=1y", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PERMANENT_REDIRECT)
                .expectHeader()
                .valueEquals("Location", "/api/workspaces/" + current + "?range=1y")
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRedirectLegacyInvalidSlugWhenItWasMigrated() {
        User owner = persistUser("migrated-slug-owner");
        Workspace workspace = createWorkspace("migrated-current", "Migrated", "migrated", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        String legacy = Unique.slug("legacy--name");
        var history = new WorkspaceSlugHistory();
        history.setWorkspace(workspace);
        history.setOldSlug(legacy);
        history.setNewSlug(workspace.getWorkspaceSlug());
        history.setChangedAt(Instant.now().minus(365, ChronoUnit.DAYS));
        workspaceSlugHistoryRepository.save(history);
        webTestClient
                .get()
                .uri("/workspaces/{slug}", legacy)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.PERMANENT_REDIRECT)
                .expectHeader()
                .valueEquals("Location", "/api/workspaces/" + workspace.getWorkspaceSlug())
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void ownerCanRenameSlugAndHistoryIsStored() {
        User owner = persistUser("slug-owner");
        Workspace workspace = createWorkspace("old-slug", "Old", "old", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        String newSlug = Unique.slug("new-slug");
        Workspace updated = workspaceService.renameSlug(workspace.getId(), newSlug);

        Workspace persisted = workspaceRepository.findById(workspace.getId()).orElseThrow();

        assertThat(updated.getWorkspaceSlug()).isEqualTo(newSlug);
        assertThat(persisted.getWorkspaceSlug()).isEqualTo(newSlug);

        List<WorkspaceSlugHistory> history =
                workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(persisted);
        assertThat(history).hasSize(1);
        assertThat(history.getFirst().getOldSlug()).isEqualTo(workspace.getWorkspaceSlug());
        assertThat(history.getFirst().getNewSlug()).isEqualTo(newSlug);
    }

    @Test
    @WithAdminUser
    void shouldKeepAllHistoryWhenWorkspaceIsRenamedMoreThanFiveTimes() {
        User owner = persistUser("slug-prune-owner");
        Workspace workspace = createWorkspace("slug-0", "Slug", "slug", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        String slug = workspace.getWorkspaceSlug();
        for (int i = 1; i <= 6; i++) {
            workspaceService.renameSlug(workspace.getId(), slug + "-" + i);
        }

        Workspace persisted = workspaceRepository.findById(workspace.getId()).orElseThrow();
        List<WorkspaceSlugHistory> history =
                workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(persisted);

        assertThat(history).hasSize(6);
        assertThat(history.getFirst().getNewSlug()).isEqualTo(slug + "-6");
        assertThat(history.getLast().getOldSlug()).isEqualTo(slug);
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
        workspaceService.renameSlug(workspaceB.getId(), Unique.slug("beta-renamed"));

        assertThatThrownBy(() -> workspaceService.renameSlug(workspaceA.getId(), workspaceB.getWorkspaceSlug()))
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
        workspaceService.renameSlug(workspaceA.getId(), Unique.slug("history-alpha-renamed"));

        CreateWorkspaceRequestDTO request = new CreateWorkspaceRequestDTO(
                workspaceA.getWorkspaceSlug(),
                "Beta",
                "beta-account",
                null,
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
        Workspace workspace = createWorkspace("install-alpha", "Alpha", "alpha", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);
        String slug = workspace.getWorkspaceSlug();

        workspaceService.renameSlug(workspace.getId(), Unique.slug("install-alpha-renamed"));

        Workspace created = installationReported(Unique.id(), Unique.id(), slug, WorkspaceSetup.AccountType.USER, null);

        assertThat(created).as("workspace should be created with fallback slug").isNotNull();
        assertThat(created.getWorkspaceSlug()).isNotEqualTo(slug);
        assertThat(created.getWorkspaceSlug()).startsWith("install-alpha".substring(0, 3));
        // provider mode lives on the Connection registry now, not on Workspace.
        assertThat(sources.findActive(created.getId()).map(SourceConnection::installationId))
                .as("GitHub App Connection should be active after the installation")
                .isPresent();
    }

    @Test
    @WithAdminUser
    void installationWithTheSameOrganizationIdentityPreservesTheWorkspaceAndSlug() {
        User existingOwner = persistUser("existing-owner");
        Workspace existing = createWorkspace("collision", "Collision", "collision", AccountType.ORG, existingOwner);
        ensureOwnerMembership(existing);
        String slug = existing.getWorkspaceSlug();
        long organizationId = Unique.id();
        existing.setOrganizationId(organizationService
                .upsertIdentity(
                        organizationId,
                        slug,
                        Objects.requireNonNull(ensureGitHubProvider().getId()))
                .getId());
        workspaceRepository.saveAndFlush(existing);

        Workspace linked =
                installationReported(Unique.id(), organizationId, slug, WorkspaceSetup.AccountType.ORGANIZATION, null);

        assertThat(linked).isNotNull();
        assertThat(linked.getId()).isEqualTo(existing.getId());
        assertThat(linked.getWorkspaceSlug()).isEqualTo(slug);
        assertThat(workspaceSlugHistoryRepository.findByWorkspaceOrderByChangedAtDesc(existing))
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRejectReuseWhenHistoryIsOld() {
        User owner = persistUser("expired-owner");
        Workspace workspace = createWorkspace("ttl-old", "Old", "old", AccountType.ORG, owner);
        ensureOwnerMembership(workspace);

        String oldSlug = workspace.getWorkspaceSlug();
        workspaceService.renameSlug(workspace.getId(), Unique.slug("ttl-new"));

        WorkspaceSlugHistory history = workspaceSlugHistoryRepository
                .findFirstByOldSlugOrderByChangedAtDesc(oldSlug)
                .orElseThrow();
        history.setChangedAt(Instant.now().minus(365, ChronoUnit.DAYS));
        workspaceSlugHistoryRepository.save(history);

        assertThatThrownBy(() -> workspaceService.renameSlug(workspace.getId(), oldSlug))
                .isInstanceOf(WorkspaceSlugConflictException.class);
    }
}
