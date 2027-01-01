package de.tum.cit.aet.hephaestus.learning.practice;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.dto.BindPracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.CreatePracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeGroupDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.ReorderRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.dto.UpdatePracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeGroupControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    WebTestClient client;

    @Autowired
    PracticeGroupRepository groups;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    CatalogService catalog;

    @Autowired
    PracticeGroupService groupService;

    @Autowired
    PracticeCatalogInstallationManager installer;

    @Test
    @WithAdminUser
    void shouldEditAndOrderGroupsNamedReorderAndOrder() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-order", "Groups", "wire-order-org", AccountType.ORG, owner);
        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-groups";
        for (String slug : List.of("reorder", "order")) {
            client.post()
                    .uri(path)
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(new CreatePracticeGroupRequestDTO(slug, slug, null, null, null, null, true))
                    .exchange()
                    .expectStatus()
                    .isCreated()
                    .expectBody(Void.class);
            client.patch()
                    .uri(path + "/" + slug)
                    .headers(TestAuthUtils.withCurrentUser())
                    .bodyValue(new UpdatePracticeGroupRequestDTO("Edited " + slug, null, null, null, true))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.name")
                    .isEqualTo("Edited " + slug);
        }
        client.put()
                .uri(path + "/order")
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(new ReorderRequestDTO(List.of("order", "reorder")))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].slug")
                .isEqualTo("order")
                .jsonPath("$[1].slug")
                .isEqualTo("reorder");
    }

    @Test
    @WithAdminUser
    void shouldConfirmTheMembersAndFeedbackWhenDeletingAGroup() {
        var workspace =
                createWorkspace("delete-group", "Groups", "delete-group-org", AccountType.ORG, persistUser("admin"));
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        WorkFixtures.active(ctx.id(), new ItemKind("github.pull_request"));
        PracticeSettingsFixtures.automaticWithWorkCopy(ctx.id());
        var group = groupService.createGroup(ctx, "focus", new GroupAttributes("Focus", null, null, null, null), true);
        String uri = "/workspaces/" + ctx.slug() + "/practice-groups/focus";
        String empty = groupTag(uri);
        client.delete()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        versions.create(new PracticeVersionService.NewPractice(
                ctx.id(),
                "one",
                new PracticeKind("change"),
                DefinitionTestFixtures.definition(),
                group.getId(),
                0,
                null));
        deleteGroup(uri, empty, 412);
        String inherited = groupTag(uri);
        groupService.setFeedbackMode(ctx, "focus", FeedbackMode.AUTOMATIC, true);
        deleteGroup(uri, inherited, 412);
        String automatic = groupTag(uri);
        groupService.setFeedbackMode(ctx, "focus", FeedbackMode.AUTOMATIC, false);
        deleteGroup(uri, automatic, 412);
        String privateCopy = groupTag(uri);
        PracticeSettingsFixtures.workCopyOff(ctx.id());
        deleteGroup(uri, privateCopy, 412);
        String noCopy = groupTag(uri);
        PracticeSettingsFixtures.defaultMode(ctx.id(), "OFF");
        deleteGroup(uri, noCopy, 412);
        String current = groupTag(uri);
        deleteGroup(uri, current, 204);
        deleteGroup(uri, current, 404);
    }

    private String groupTag(String uri) {
        return Objects.requireNonNull(client.get()
                        .uri(uri)
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(PracticeGroupDTO.class)
                        .returnResult()
                        .getResponseBody())
                .etag();
    }

    private void deleteGroup(String uri, String tag, int status) {
        client.delete()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldMoveAGroupWithoutAppendingADefinitionVersion() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-group", "Groups", "wire-group-org", AccountType.ORG, owner);
        WorkFixtures.active(workspace.getId(), new ItemKind("github.pull_request"));
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "grouped-definition",
                new PracticeKind("change"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        var group = new PracticeGroup();
        group.setWorkspaceId(workspace.getId());
        group.setSlug("destination");
        group.setName("Destination");
        groups.saveAndFlush(group);
        String version =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        client.put()
                .uri("/workspaces/{workspace}/practices/{slug}/group", workspace.getWorkspaceSlug(), practice.getSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new BindPracticeGroupRequestDTO(group.getSlug()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.groupSlug")
                .isEqualTo(group.getSlug())
                .jsonPath("$.currentVersion.id")
                .isEqualTo(version);
    }

    @Test
    @WithAdminUser
    void shouldStoreDeveloperVisibilityInTheInitialGroupCreation() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-hidden-group", "Groups", "hidden-group-org", AccountType.ORG, owner);
        client.post()
                .uri("/workspaces/{workspace}/practice-groups", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeGroupRequestDTO(
                        "hidden-group", "Hidden group", null, null, null, null, false))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.shownToPeople")
                .isEqualTo(false);
        var stored = groups.findByWorkspaceIdAndSlug(workspace.getId(), "hidden-group")
                .orElseThrow();
        assertThat(stored.isShownToPeople()).isFalse();
        client.get()
                .uri("/workspaces/{workspace}/practice-groups/{slug}", workspace.getWorkspaceSlug(), stored.getSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectHeader()
                .exists("ETag")
                .expectBody()
                .jsonPath("$.shownToPeople")
                .isEqualTo(false);
    }

    @Test
    @WithAdminUser
    void shouldResetCatalogGroupMetadataAndPreserveIndependentControls() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-group-reset", "Reset", "group-reset-org", AccountType.ORG, owner);
        installer.install(workspace.getId());
        var source = catalog.effectiveCatalog().installableGroups().getFirst();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        groupService.updateGroup(
                ctx, source.slug(), new GroupAttributes("Edited group", "Local description", 7, null, null), false);
        groupService.setFeedbackMode(ctx, source.slug(), FeedbackMode.OFF, null);
        String uri = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-groups/" + source.slug();
        String tag = Objects.requireNonNull(client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseHeaders()
                .getETag());
        client.delete()
                .uri(uri + "/catalog-customization")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        client.delete()
                .uri(uri + "/catalog-customization")
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.name")
                .isEqualTo(source.effective().name())
                .jsonPath("$.position")
                .isEqualTo(7)
                .jsonPath("$.shownToPeople")
                .isEqualTo(false)
                .jsonPath("$.feedbackMode.override")
                .isEqualTo("OFF");
        var stored = groups.findByWorkspaceIdAndSlug(workspace.getId(), source.slug())
                .orElseThrow();
        assertThat(stored.getName()).isEqualTo(source.effective().name());
        assertThat(stored.getDescription()).isEqualTo(source.effective().description());
        assertThat(stored.getIcon()).isEqualTo(source.effective().icon());
        assertThat(stored.getColor()).isEqualTo(source.effective().color());
        assertThat(stored.getCatalogBase()).isEqualTo(source.effective());
        assertThat(stored.getPosition()).isEqualTo(7);
        assertThat(stored.isShownToPeople()).isFalse();
        assertThat(stored.getFeedbackMode()).isEqualTo(FeedbackMode.OFF);
    }
}
