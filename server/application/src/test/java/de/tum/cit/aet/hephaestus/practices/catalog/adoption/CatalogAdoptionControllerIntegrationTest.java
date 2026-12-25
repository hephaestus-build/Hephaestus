package de.tum.cit.aet.hephaestus.practices.catalog.adoption;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.GroupAttributes;
import de.tum.cit.aet.hephaestus.practices.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.catalog.InstanceCatalog;
import de.tum.cit.aet.hephaestus.practices.curated.adoption.CatalogAdoptionController;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

@ResourceLock(value = InstanceCatalog.LOCK, mode = ResourceAccessMode.READ)
class CatalogAdoptionControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    CatalogService catalog;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeGroupService groups;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @WithAdminUser
    void shouldRequireTheCurrentPreviewBeforeAdoption() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-preview", "Adopt", "adopt-org", AccountType.ORG, owner);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        client.post()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/{slug}",
                        workspace.getWorkspaceSlug(),
                        source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRejectAStalePreviewWithoutChangingTheWorkspacePractice() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-stale", "Adopt", "adopt-org", AccountType.ORG, owner);
        var source = catalog.effectiveCatalog().installablePractices().getFirst();
        var before = practices
                .findByWorkspaceIdAndSlug(workspace.getId(), source.slug())
                .map(practice ->
                        Objects.requireNonNull(practice.getCurrentVersion().getId()));
        client.post()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/{slug}",
                        workspace.getWorkspaceSlug(),
                        source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format("stale"))
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        assertThat(practices
                        .findByWorkspaceIdAndSlug(workspace.getId(), source.slug())
                        .map(practice -> Objects.requireNonNull(
                                practice.getCurrentVersion().getId())))
                .isEqualTo(before);
    }

    @Test
    @WithAdminUser
    void shouldAdoptACatalogPracticeWithNoModeOfItsOwn() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-mode", "Adopt", "adopt-org", AccountType.ORG, owner);
        var source = catalog.effectiveCatalog().installablePractices().stream()
                .filter(offer -> practices
                        .findByWorkspaceIdAndSlug(workspace.getId(), offer.slug())
                        .isEmpty())
                .findFirst()
                .orElseThrow();
        var preview = client.get()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/{slug}",
                        workspace.getWorkspaceSlug(),
                        source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.inheritedFeedbackMode")
                .isNotEmpty()
                .jsonPath("$.inheritedFeedbackModeSource")
                .isNotEmpty()
                .jsonPath("$.inheritedWorkCopyEnabled")
                .isEqualTo(false)
                .returnResult();
        client.post()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/{slug}",
                        workspace.getWorkspaceSlug(),
                        source.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .header(
                        "If-Match",
                        Objects.requireNonNull(preview.getResponseHeaders().getETag()))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        assertThat(jdbc.queryForList(
                        "SELECT feedback_mode FROM practice WHERE workspace_id=? AND slug=?",
                        String.class,
                        workspace.getId(),
                        source.slug()))
                .singleElement()
                .isNull();
    }

    @Test
    @WithAdminUser
    void shouldAdoptACatalogGroupsPracticesWithNoModeSoTheyFollowTheGroup() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-group-mode", "Adopt", "adopt-org", AccountType.ORG, owner);
        var offer = catalog.effectiveCatalog().installableGroups().stream()
                .filter(group -> catalog.effectiveCatalog().installablePractices().stream()
                        .anyMatch(practice ->
                                group.slug().equals(practice.effective().groupSlug())))
                .findFirst()
                .orElseThrow();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        groups.createGroup(ctx, offer.slug(), new GroupAttributes("Mine", null, null, null, null), true);
        groups.setFeedbackMode(ctx, offer.slug(), FeedbackMode.OFF, null);
        var preview = client.get()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/groups/{slug}",
                        workspace.getWorkspaceSlug(),
                        offer.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practices[0].inheritedFeedbackMode")
                .isEqualTo("OFF")
                .jsonPath("$.practices[0].inheritedFeedbackModeSource")
                .isEqualTo("GROUP")
                .returnResult();
        client.post()
                .uri(
                        "/workspaces/{workspace}/practice-catalog/adoption/groups/{slug}",
                        workspace.getWorkspaceSlug(),
                        offer.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .header(
                        "If-Match",
                        Objects.requireNonNull(preview.getResponseHeaders().getETag()))
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Void.class);
        var adoptedModes = jdbc.queryForList(
                "SELECT p.feedback_mode FROM practice p JOIN practice_group g ON g.id = p.group_id"
                        + " WHERE p.workspace_id=? AND g.slug=?",
                String.class,
                workspace.getId(),
                offer.slug());
        assertThat(adoptedModes).isNotEmpty().containsOnlyNulls();
        // The group was empty, so the adoption added every practice in it, with one audit row each.
        AuditedRequestCheck.acceptBulk(CatalogAdoptionController.class, "adoptGroup", adoptedModes.size());
    }
}
