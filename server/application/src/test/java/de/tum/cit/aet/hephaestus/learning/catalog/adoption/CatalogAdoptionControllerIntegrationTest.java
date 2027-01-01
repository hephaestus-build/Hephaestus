package de.tum.cit.aet.hephaestus.learning.catalog.adoption;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogEntry;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogEntryRepository;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogEntryType;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.learning.catalog.PracticeCatalogInstallationManager;
import de.tum.cit.aet.hephaestus.learning.catalog.dto.CatalogPracticeUpdateDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.practice.GroupAttributes;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.learning.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.json.JsonMapper;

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
    @FixtureSql.Rows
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
    void shouldRejectPracticeAdoptionWhenTheInheritedModeChanges() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-stale", "Adopt", "adopt-org", AccountType.ORG, owner);
        String slug =
                catalog.effectiveCatalog().installablePractices().getFirst().slug();
        PracticeSettingsFixtures.defaultMode(workspace.getId(), "OFF");
        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-catalog/adoption/" + slug;
        String tag = previewTag(path);

        PracticeSettingsFixtures.defaultMode(workspace.getId(), "ON_REQUEST");
        expectStale(path, tag);
        assertThat(practices.findByWorkspaceIdAndSlug(workspace.getId(), slug)).isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRejectGroupAdoptionWhenTheWorkCopyChoiceChanges() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("adopt-copy", "Adopt", "adopt-org", AccountType.ORG, owner);
        String group = catalog.effectiveCatalog().installablePractices().stream()
                .map(offer -> offer.effective().groupSlug())
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow();
        PracticeSettingsFixtures.automaticWithWorkCopy(workspace.getId());
        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-catalog/adoption/groups/" + group;
        String tag = previewTag(path);

        PracticeSettingsFixtures.workCopyOff(workspace.getId());
        expectStale(path, tag);
        assertThat(jdbc.queryForList("SELECT slug FROM practice WHERE workspace_id=?", String.class, workspace.getId()))
                .isEmpty();
    }

    private String previewTag(String path) {
        var preview = client.get()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult();
        return Objects.requireNonNull(preview.getResponseHeaders().getETag());
    }

    private void expectStale(String path, String tag) {
        client.post()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", tag)
                .exchange()
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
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

    /** An entry whose script the update could not convert stays with the instance admin until a save replaces it. */
    @Test
    @WithAdminUser
    void shouldInstallTheCatalogAndAdoptAGroupWithoutAPracticeThatStillHasAScript(
            @Autowired PracticeCatalogInstallationManager installer,
            @Autowired CatalogEntryRepository entries,
            @Autowired JsonMapper mapper) {
        var owner = persistUser("admin");
        String group = catalog.effectiveCatalog().installablePractices().stream()
                .map(offer -> offer.effective().groupSlug())
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow();
        String slug = "still-has-a-script";
        var kind = new ItemKind("github.pull_request");
        var definition = DefinitionTestFixtures.definition();
        var scripted = new CatalogEntry(CatalogEntryType.PRACTICE, slug);
        scripted.setKind(PracticeKind.of(kind));
        scripted.setDefinition(mapper.valueToTree(new CatalogPracticeDocument(
                        PracticeKind.of(kind),
                        group,
                        DefinitionTestFixtures.withScript(definition, "export default {};"))
                .content()));
        entries.saveAndFlush(scripted);

        var shown = catalog.practiceView(catalog.practice(slug));
        assertThat(shown.offered()).isFalse();
        assertThat(shown.excluded()).isFalse();
        assertThat(shown.blockedReason()).contains("still has a script");

        var installed = createWorkspace("install-scripted", "Install", "install-org", AccountType.ORG, owner);
        installer.install(installed.getId());
        assertThat(practices.findByWorkspaceId(installed.getId()))
                .isNotEmpty()
                .noneMatch(practice -> practice.getSlug().equals(slug));

        var workspace = createWorkspace("adopt-scripted", "Adopt", "adopt-org", AccountType.ORG, owner);
        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-catalog/adoption/groups/" + group;
        client.post()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", previewTag(path))
                .exchange()
                .expectStatus()
                .is2xxSuccessful()
                .expectBody(Void.class);
        var adopted = practices.findByWorkspaceId(workspace.getId());
        assertThat(adopted)
                .isNotEmpty()
                .noneMatch(practice -> practice.getSlug().equals(slug));
        AuditedRequestCheck.acceptBulk(CatalogAdoptionController.class, "adoptGroup", adopted.size());

        client.put()
                .uri("/admin/practice-catalog/practices/{slug}", slug)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-Match", EntityTagPrecondition.format(shown.etag()))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CatalogPracticeUpdateDTO(
                        PracticeKind.of(kind).value(),
                        group,
                        DefinitionTestFixtures.authoring(definition),
                        shown.position()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.offered")
                .isEqualTo(true)
                .jsonPath("$.blockedReason")
                .isEmpty();
        entries.deleteById(new CatalogEntry.Id(CatalogEntryType.PRACTICE, slug));
    }
}
