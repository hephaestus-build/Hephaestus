package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthProperties;
import de.tum.cit.aet.hephaestus.platform.errors.ProblemType;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogCustomizationService;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogService;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.practices.practice.dto.BindPracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeSendingRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeSendingRequestDTO.Change;
import de.tum.cit.aet.hephaestus.practices.practice.dto.ChangePracticeSendingRequestDTO.Settings;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CreatePracticeGroupRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.MovePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.SetFeedbackModeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReadSource;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReads;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.version.ReviewedBy;
import de.tum.cit.aet.hephaestus.practices.version.ScanDefinition;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

class PracticeCatalogControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private AuthProperties authProperties;

    @Autowired
    WebTestClient client;

    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    CatalogService catalog;

    @Autowired
    CatalogCustomizationService customization;

    @Autowired
    PracticeRepository practices;

    @Autowired
    PracticeGroupRepository groups;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    @WithAdminUser
    void shouldRefuseAReservedPracticeIdentifierWithoutChangingGroupIdentifiers() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("route-slugs", "Route slugs", "route-org", AccountType.ORG, owner);
        client.post()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "scans",
                        "scm.pull_request",
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.slug")
                .exists();
        assertThat(practices.findByWorkspaceIdAndSlug(workspace.getId(), "scans"))
                .isEmpty();
        client.post()
                .uri("/workspaces/{workspace}/practice-groups", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeGroupRequestDTO("scans", "Scan work", null, null, null, null, true))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(
                        "Location",
                        authProperties.apiBaseUrl() + "/workspaces/" + workspace.getWorkspaceSlug()
                                + "/practice-groups/scans")
                .expectBody(Void.class);
        assertThat(groups.findByWorkspaceIdAndSlug(workspace.getId(), "scans")).isPresent();
    }

    @Test
    @WithAdminUser
    void shouldPersistAnEventFreeScanWithItsOwnReadRequirements() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-scan", "Scan", "wire-scan-org", AccountType.ORG, owner);
        var reads = new PracticeReads(
                "3.3.0", List.of(new PracticeReadSource(new SourceKind("scm.repository.tree"), ReadNeed.COMPLETE)));
        var definition = new PracticeDefinition(
                "Keep repository code clear",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                reads,
                new ReviewedBy(ReviewedByKind.HEPHAESTUS, null, List.of()),
                "Each selected file clearly expresses its purpose.",
                null,
                new ScanDefinition(
                        new ItemKind("scm.file"),
                        List.of("src/**/*.ts"),
                        List.of("dist/**"),
                        List.of("src/**/*"),
                        reads),
                false,
                new PracticeGuidance(null, null, null, null, null));
        client.post()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "repository-scan", "scm.repository", DefinitionTestFixtures.authoring(definition), null, null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectHeader()
                .valueEquals(
                        "Location",
                        authProperties.apiBaseUrl() + "/workspaces/" + workspace.getWorkspaceSlug()
                                + "/practices/repository-scan")
                .expectBody()
                .jsonPath("$.currentVersion.definition.reviewOn.events")
                .isEmpty()
                .jsonPath("$.currentVersion.definition.about")
                .isEmpty()
                .jsonPath("$.currentVersion.definition.scan.reads.sources[0].need")
                .isEqualTo("COMPLETE");
        client.get()
                .uri("/workspaces/{workspace}/practices/repository-scan", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("scm.repository")
                .jsonPath("$.currentVersion.definition.scan.itemKind")
                .isEqualTo("scm.file")
                .jsonPath("$.currentVersion.definition.scan.reads.contract")
                .isEqualTo("3.3.0")
                .jsonPath("$.currentVersion.definition.scan.reads.sources[0].source")
                .isEqualTo("scm.repository.tree")
                .jsonPath("$.currentVersion.definition.scan.context[0]")
                .isEqualTo("src/**/*");
    }

    @Test
    @WithAdminUser
    void shouldPersistEventFreeGuidanceWithoutAutomatedReadRequirements() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-no-review", "Guidance", "wire-no-review-org", AccountType.ORG, owner);
        var definition = new PracticeDefinition(
                "Discuss team decisions",
                new ReviewOn(List.of(), Map.of()),
                null,
                null,
                new PracticeReads("3.3.0", List.of()),
                new ReviewedBy(ReviewedByKind.NOBODY, null, List.of()),
                "Discuss the decisions that affect the team.",
                null,
                null,
                false,
                new PracticeGuidance("Keeps the team informed.", null, null, null, null));
        client.post()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "team-decisions", "scm.pull_request", DefinitionTestFixtures.authoring(definition), null, null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.currentVersion.definition.reviewedBy.by")
                .isEqualTo("NOBODY")
                .jsonPath("$.currentVersion.definition.reads.sources")
                .isEmpty()
                .jsonPath("$.currentVersion.definition.guidance.whyItMatters")
                .isEqualTo("Keeps the team informed.");
        client.get()
                .uri("/workspaces/{workspace}/practices/team-decisions", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.currentVersion.definition.reviewOn.events")
                .isEmpty()
                .jsonPath("$.currentVersion.definition.reviewedBy.by")
                .isEqualTo("NOBODY")
                .jsonPath("$.currentVersion.definition.script")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldExposeStringIdsAndTheCurrentDefinition() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-practice", "Wire", "wire-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "wire-definition",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        client.get()
                .uri("/workspaces/{workspace}/practices/{slug}", workspace.getWorkspaceSlug(), practice.getSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(practice.getId().toString())
                .jsonPath("$.currentVersion.definition.criteria")
                .isEqualTo(DefinitionTestFixtures.definition().criteria());
    }

    @Test
    @WithAdminUser
    void shouldReplaceFeedbackModeAndRestoreInheritance() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-mode", "Modes", "wire-mode-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "mode-definition",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        String uri =
                "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/" + practice.getSlug() + "/feedback-mode";
        client.patch()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SetFeedbackModeRequestDTO(FeedbackMode.OFF, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedbackMode.override")
                .isEqualTo("OFF")
                .jsonPath("$.feedbackMode.effective")
                .isEqualTo("OFF");
        client.patch()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SetFeedbackModeRequestDTO(null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedbackMode.override")
                .isEmpty()
                .jsonPath("$.feedbackMode.effective")
                .isEqualTo("AUTOMATIC");
    }

    @Test
    @WithAdminUser
    void shouldUndoMixedSendingModesAndRefuseAStaleBatch() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("batch-sending", "Batch sending", "batch-sending-org", AccountType.ORG, owner);
        createGroup(workspace.getWorkspaceSlug(), "course");
        var group = groups.findByWorkspaceIdAndSlug(workspace.getId(), "course").orElseThrow();
        var definition = DefinitionTestFixtures.definition();
        var chosen = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "chosen", new ItemKind("scm.pull_request"), definition, group.getId(), 0, null));
        var undecided = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "undecided", new ItemKind("scm.pull_request"), definition, group.getId(), 1, null));
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC',work_copy_enabled=false,sending_decided=true WHERE id=?",
                chosen.getId());
        jdbc.update(
                "UPDATE practice SET feedback_mode='OFF',work_copy_enabled=true,sending_decided=false WHERE id=?",
                undecided.getId());
        var earlierChosen = new Settings(FeedbackMode.AUTOMATIC, false, true);
        var earlierUndecided = new Settings(FeedbackMode.OFF, true, false);
        var requested = new Settings(FeedbackMode.ON_REQUEST, true, true);
        var first = new Change(chosen.getId().toString(), group.getSlug(), earlierChosen, requested);
        var second = new Change(undecided.getId().toString(), group.getSlug(), earlierUndecided, requested);
        var stale = new Change(second.practiceId(), group.getSlug(), requested, requested);
        var path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback-modes";
        String settings = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-settings";
        var tag = Objects.requireNonNull(readPracticePage(settings)
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseHeaders()
                .getETag());
        changeSending(path, tag, List.of(first, stale))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        changeSending(path, tag, List.of(first, second))
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        var nextTag = Objects.requireNonNull(client.patch()
                .uri(settings)
                .header("If-Match", tag)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("defaultFeedbackMode", "AUTOMATIC", "workCopyEnabled", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .returnResult()
                .getResponseHeaders()
                .getETag());
        var undo = List.of(
                new Change(first.practiceId(), first.groupSlug(), first.next(), first.expected()),
                new Change(second.practiceId(), second.groupSlug(), second.next(), second.expected()));
        changeSending(path, tag, undo).expectStatus().isEqualTo(412).expectBody(Void.class);
        changeSending(path, nextTag, undo).expectStatus().isNoContent().expectBody(Void.class);
        changeSending(
                        path,
                        tag,
                        List.of(new Change(
                                second.practiceId(),
                                second.groupSlug(),
                                earlierUndecided,
                                new Settings(null, true, true))))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        var restoredChosen = practices
                .findByIdAndWorkspaceId(chosen.getId(), workspace.getId())
                .orElseThrow();
        var restoredUndecided = practices
                .findByIdAndWorkspaceId(undecided.getId(), workspace.getId())
                .orElseThrow();
        assertThat(new Settings(
                        restoredChosen.getFeedbackMode(),
                        restoredChosen.isWorkCopyEnabled(),
                        restoredChosen.isSendingDecided()))
                .isEqualTo(earlierChosen);
        assertThat(new Settings(
                        restoredUndecided.getFeedbackMode(),
                        restoredUndecided.isWorkCopyEnabled(),
                        restoredUndecided.isSendingDecided()))
                .isEqualTo(earlierUndecided);
    }

    private WebTestClient.ResponseSpec changeSending(String path, String tag, List<Change> changes) {
        return client.patch()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new ChangePracticeSendingRequestDTO(tag, changes))
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldTurnAPracticesWorkCopyOffAndOnAgainAndResetItWithTheOverride() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-copy", "Copies", "wire-copy-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "copy-definition",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        String uri =
                "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/" + practice.getSlug() + "/feedback-mode";
        assertWorkCopy(uri, new SetFeedbackModeRequestDTO(FeedbackMode.AUTOMATIC, false), false);
        assertWorkCopy(uri, new SetFeedbackModeRequestDTO(FeedbackMode.AUTOMATIC, true), true);
        assertWorkCopy(uri, new SetFeedbackModeRequestDTO(FeedbackMode.AUTOMATIC, false), false);
        // A reset leaves no switch of its own behind, so a later mode does not bring back the old "off".
        assertWorkCopy(uri, new SetFeedbackModeRequestDTO(null, null), true);
        assertWorkCopy(uri, new SetFeedbackModeRequestDTO(FeedbackMode.AUTOMATIC, null), true);
    }

    private void assertWorkCopy(String uri, SetFeedbackModeRequestDTO body, boolean workCopyEnabled) {
        client.patch()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedbackMode.workCopyEnabled")
                .isEqualTo(workCopyEnabled);
    }

    @Test
    @WithAdminUser
    void shouldStopAndResumeAPracticeWithoutChangingItsVersionModeOrGroup() {
        var workspace = createWorkspace("wire-stop", "Stop", "wire-stop-org", AccountType.ORG, persistUser("admin"));
        createGroup(workspace.getWorkspaceSlug(), "stop-group");
        var practice = created(workspace, "stopped-definition");
        jdbc.update(
                "UPDATE practice SET feedback_mode = 'AUTOMATIC',"
                        + " group_id = (SELECT id FROM practice_group WHERE workspace_id = ? AND slug = 'stop-group')"
                        + " WHERE id = ?",
                workspace.getId(),
                practice.getId());
        var before = kept(practice);
        String uri = "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/" + practice.getSlug();

        setState(uri, "STOPPED")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("STOPPED")
                .jsonPath("$.currentVersion.id")
                .isEqualTo(String.valueOf(before.get("current_version_id")));

        assertThat(state(practice)).isEqualTo("STOPPED");
        assertThat(kept(practice)).isEqualTo(before);
        assertThat(audits(practice)).isEqualTo(1);
        var stoppedAt = stoppedAt(practice);
        assertThat(stoppedAt).isNotNull();
        // The list still shows it, and it keeps the time of the first stop when the request comes again.
        client.get()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.slug == 'stopped-definition')].state")
                .isEqualTo("STOPPED");
        setState(uri, "STOPPED").expectStatus().isOk().expectBody(Void.class);
        assertThat(stoppedAt(practice)).isEqualTo(stoppedAt);
        assertThat(audits(practice)).isEqualTo(1);

        setState(uri, "ACTIVE")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.state")
                .isEqualTo("ACTIVE");
        assertThat(state(practice)).isEqualTo("ACTIVE");
        assertThat(kept(practice)).isEqualTo(before);
        assertThat(stoppedAt(practice)).isEqualTo(stoppedAt);
        assertThat(audits(practice)).isEqualTo(2);
        setState(uri, "ACTIVE").expectStatus().isOk().expectBody(Void.class);
        assertThat(audits(practice)).isEqualTo(2);
    }

    @Test
    @WithAdminUser
    void shouldRefuseToMakeAPracticeInUseADraftAndToStopADraft() {
        var workspace = createWorkspace("wire-draft", "Draft", "wire-draft-org", AccountType.ORG, persistUser("admin"));
        var practice = created(workspace, "in-use");
        String uri = "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/";

        setState(uri + "in-use", "DRAFT").expectStatus().isBadRequest().expectBody(Void.class);
        assertThat(state(practice)).isEqualTo("ACTIVE");
        client.patch()
                .uri(uri + "in-use/state")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        jdbc.update("UPDATE practice SET state = 'DRAFT' WHERE id = ?", practice.getId());
        setState(uri + "in-use", "STOPPED").expectStatus().isNotFound().expectBody(Void.class);
        setState(uri + "in-use", "ACTIVE").expectStatus().isNotFound().expectBody(Void.class);
        assertThat(state(practice)).isEqualTo("DRAFT");
    }

    @Test
    @WithMentorUser
    void shouldRefuseToStopAPracticeWhenTheCallerIsAMemberOrAdministersAnotherWorkspace() {
        var caller = persistUser("mentor");
        var workspace =
                createWorkspace("wire-member", "Member", "wire-member-org", AccountType.ORG, persistUser("stop-owner"));
        ensureMembership(workspace, caller, Membership.WorkspaceRole.MEMBER);
        var practice = created(workspace, "not-theirs");
        var own = createWorkspace("wire-other", "Other", "wire-other-org", AccountType.ORG, caller);
        var foreign = createWorkspace(
                "wire-foreign", "Foreign", "wire-foreign-org", AccountType.ORG, persistUser("far-owner"));
        var hidden = created(foreign, "far-away");

        deleteStatus("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/not-theirs", "\"old\"", 403);
        setState("/workspaces/" + workspace.getWorkspaceSlug() + "/practices/not-theirs", "STOPPED")
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        setState("/workspaces/" + own.getWorkspaceSlug() + "/practices/far-away", "STOPPED")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        setState("/workspaces/" + foreign.getWorkspaceSlug() + "/practices/far-away", "STOPPED")
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(state(practice)).isEqualTo("ACTIVE");
        assertThat(state(hidden)).isEqualTo("ACTIVE");
    }

    @Test
    @WithMentorUser
    void shouldKeepPracticePagesAndPrivateFilesInsideTheWorkspaceAndRole() {
        var caller = persistUser("mentor");
        var workspace =
                createWorkspace("page-member", "Member", "page-member-org", AccountType.ORG, persistUser("page-owner"));
        ensureMembership(workspace, caller, Membership.WorkspaceRole.MEMBER);
        var practice = created(workspace, "visible");
        var undecided = created(workspace, "undecided");
        jdbc.update(
                "UPDATE practice SET feedback_mode = 'AUTOMATIC', sending_decided = true WHERE id = ?",
                practice.getId());
        var own = createWorkspace("page-own", "Own", "page-own-org", AccountType.ORG, caller);

        String path = "/workspaces/" + workspace.getWorkspaceSlug() + "/practice-pages";
        String id = practice.getId().toString();
        readPracticePage(path)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].slug")
                .isEqualTo("visible");
        readPracticePage(path + "/" + id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practice.id")
                .isEqualTo(id)
                .jsonPath("$.currentVersion")
                .doesNotExist();
        readPracticePage(path + "/" + undecided.getId()).expectStatus().isNotFound();
        readPracticePage(path + "/9223372036854775808").expectStatus().isBadRequest();
        readPracticePage(path + "/not-an-id").expectStatus().isBadRequest();
        for (String endpoint : List.of("/admin", "/" + id + "/admin", "/" + id + "/files")) {
            readPracticePage(path + endpoint).expectStatus().isForbidden();
        }

        String ownPath = "/workspaces/" + own.getWorkspaceSlug() + "/practice-pages/" + id;
        for (String endpoint : List.of("", "/admin", "/files")) {
            readPracticePage(ownPath + endpoint).expectStatus().isNotFound();
        }
    }

    private WebTestClient.ResponseSpec readPracticePage(String path) {
        return client.get().uri(path).headers(TestAuthUtils.withCurrentUser()).exchange();
    }

    @Test
    @WithAdminUser
    void shouldDeleteOnlyThePracticeAndStateThatTheAdminRead() {
        var workspace = createWorkspace("wire-delete", "Delete", "delete-org", AccountType.ORG, persistUser("admin"));
        var practice = created(workspace, "confirm");
        String uri = "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/confirm";
        String initial = readTag(uri);
        deleteStatus(uri, "invalid", 400);
        deleteStatus(uri, "*", 412);
        deleteStatus(uri, "W/" + initial, 412);
        deleteStatus(uri, "\"" + "a".repeat(1024) + "\"", 412);
        versions.append(practice, DefinitionTestFixtures.rename(DefinitionTestFixtures.definition(), "New name"), null);
        deleteStatus(uri, initial, 412);
        String edited = readTag(uri);
        setState(uri, "STOPPED").expectStatus().isOk().expectBody(Void.class);
        deleteStatus(uri, edited, 412);
        String stopped = readTag(uri);
        deleteStatus(uri, stopped, 204);
        deleteStatus(uri, stopped, 404);
        var replacement = created(workspace, "confirm");
        deleteStatus(uri, initial, 412);
        assertThat(state(replacement)).isEqualTo("ACTIVE");
    }

    private String readTag(String uri) {
        return Objects.requireNonNull(client.get()
                        .uri(uri)
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody(PracticeDTO.class)
                        .returnResult()
                        .getResponseBody())
                .etag();
    }

    private void deleteStatus(String uri, String tag, int status) {
        client.delete()
                .uri(uri)
                .header("If-Match", tag)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    private Practice created(Workspace workspace, String slug) {
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                slug,
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
    }

    private WebTestClient.ResponseSpec setState(String practiceUri, String state) {
        return client.patch()
                .uri(practiceUri + "/state")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("state", state))
                .exchange();
    }

    private @Nullable String state(Practice practice) {
        return jdbc.queryForObject("SELECT state FROM practice WHERE id = ?", String.class, practice.getId());
    }

    private @Nullable Timestamp stoppedAt(Practice practice) {
        return jdbc.queryForObject("SELECT stopped_at FROM practice WHERE id = ?", Timestamp.class, practice.getId());
    }

    /** What a stop and a resume leave as it was. */
    private Map<String, @Nullable Object> kept(Practice practice) {
        return jdbc.queryForMap(
                "SELECT p.current_version_id, v.review_digest, p.feedback_mode, p.group_id,"
                        + " (SELECT count(*) FROM practice_version a WHERE a.practice_id = p.id) AS versions"
                        + " FROM practice p JOIN practice_version v ON v.id = p.current_version_id WHERE p.id = ?",
                practice.getId());
    }

    private int audits(Practice practice) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM config_audit_event WHERE entity_type = 'PRACTICE_DEFINITION' AND entity_id = ?",
                Integer.class,
                practice.getId().toString()));
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenNonmemberReadsAdminDefinitions() {
        persistUser("mentor");
        var owner = persistUser("wire-owner");
        var workspace = createWorkspace("wire-private", "Private", "wire-private-org", AccountType.ORG, owner);
        client.get()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldNameTheConflictWhenAPracticeSlugIsInUse() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-slug", "Slug", "slug-org", AccountType.ORG, owner);
        versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "slug-in-use",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));

        client.post()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "slug-in-use",
                        "scm.pull_request",
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_SLUG_CONFLICT.uri().toString());
    }

    @Test
    @WithAdminUser
    void shouldRejectAStaleDefinitionWithoutAppendingAVersion() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-stale", "Stale", "stale-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "stale-definition",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        var firstId = Objects.requireNonNull(practice.getCurrentVersion().getId());
        var second = versions.append(
                practice, DefinitionTestFixtures.rename(DefinitionTestFixtures.definition(), "New name"), null);
        client.patch()
                .uri("/workspaces/{workspace}/practices/{slug}", workspace.getWorkspaceSlug(), practice.getSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdatePracticeRequestDTO(
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        firstId.toString(),
                        new BindPracticeGroupRequestDTO("missing")))
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_VERSION_CHANGED.uri().toString())
                .jsonPath("$.currentVersionId")
                .isEqualTo(Objects.requireNonNull(second.getId()).toString());
        assertThat(presenter.history(practice)).hasSize(2);
    }

    @Test
    @WithAdminUser
    void shouldSaveDefinitionAndPlacementTogetherOrKeepBothOnRefusal() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-save", "Practice save", "save-org", AccountType.ORG, owner);
        var root = "/workspaces/" + workspace.getWorkspaceSlug();
        for (String slug : List.of("original", "destination")) {
            client.post()
                    .uri(root + "/practice-groups")
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(new CreatePracticeGroupRequestDTO(slug, slug, null, null, null, null, true))
                    .exchange()
                    .expectStatus()
                    .isCreated();
        }
        var definition = DefinitionTestFixtures.definition();
        var originalGroup =
                groups.findByWorkspaceIdAndSlug(workspace.getId(), "original").orElseThrow();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "practice-save",
                new ItemKind("scm.pull_request"),
                definition,
                originalGroup.getId(),
                3,
                null));
        var version =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        var uri = root + "/practices/" + practice.getSlug();
        var rename = DefinitionTestFixtures.authoring(DefinitionTestFixtures.rename(definition, "Revised practice"));

        updatePractice(uri, new UpdatePracticeRequestDTO(rename, version, new BindPracticeGroupRequestDTO("missing")))
                .expectStatus()
                .isNotFound();
        client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.currentVersion.id")
                .isEqualTo(version)
                .jsonPath("$.currentVersion.definition.name")
                .isEqualTo(definition.name())
                .jsonPath("$.groupSlug")
                .isEqualTo("original")
                .jsonPath("$.position")
                .isEqualTo(3);
        assertThat(presenter.history(practice)).hasSize(1);

        var saved = updatePractice(
                        uri,
                        new UpdatePracticeRequestDTO(rename, version, new BindPracticeGroupRequestDTO("destination")))
                .expectStatus()
                .isOk()
                .expectBody(PracticeDTO.class)
                .returnResult()
                .getResponseBody();
        var next = Objects.requireNonNull(saved).currentVersion().id();
        assertThat(next).isNotEqualTo(version);
        client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.currentVersion.id")
                .isEqualTo(next)
                .jsonPath("$.currentVersion.definition.name")
                .isEqualTo("Revised practice")
                .jsonPath("$.groupSlug")
                .isEqualTo("destination")
                .jsonPath("$.position")
                .isEqualTo(0);

        var definitionOnly =
                Objects.requireNonNull(updatePractice(uri, new UpdatePracticeRequestDTO(rename, next, null))
                        .expectStatus()
                        .isOk()
                        .expectBody(PracticeDTO.class)
                        .returnResult()
                        .getResponseBody());
        assertThat(definitionOnly.groupSlug()).isEqualTo("destination");
        updatePractice(
                        uri,
                        new UpdatePracticeRequestDTO(
                                rename, definitionOnly.currentVersion().id(), new BindPracticeGroupRequestDTO(null)))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.groupSlug")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void shouldRefuseAnotherWorkspacesGroupWithoutChangingEitherWorkspace() {
        var owner = persistUser("admin");
        var local = createWorkspace("save-local", "Local", "save-local-org", AccountType.ORG, owner);
        var foreign = createWorkspace("save-foreign", "Foreign", "save-foreign-org", AccountType.ORG, owner);
        createGroup(local.getWorkspaceSlug(), "original");
        createGroup(foreign.getWorkspaceSlug(), "foreign-only");
        var definition = DefinitionTestFixtures.definition();
        var localGroup =
                groups.findByWorkspaceIdAndSlug(local.getId(), "original").orElseThrow();
        var foreignGroup =
                groups.findByWorkspaceIdAndSlug(foreign.getId(), "foreign-only").orElseThrow();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                local.getId(),
                "local-practice",
                new ItemKind("scm.pull_request"),
                definition,
                localGroup.getId(),
                3,
                null));
        versions.create(new PracticeVersionService.NewPractice(
                foreign.getId(),
                "foreign-practice",
                new ItemKind("scm.pull_request"),
                definition,
                foreignGroup.getId(),
                0,
                null));
        var version =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        var uri = "/workspaces/" + local.getWorkspaceSlug() + "/practices/" + practice.getSlug();
        var rename = DefinitionTestFixtures.authoring(DefinitionTestFixtures.rename(definition, "Revised practice"));

        updatePractice(
                        uri,
                        new UpdatePracticeRequestDTO(rename, version, new BindPracticeGroupRequestDTO("foreign-only")))
                .expectStatus()
                .isNotFound();

        client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.currentVersion.id")
                .isEqualTo(version)
                .jsonPath("$.currentVersion.definition.name")
                .isEqualTo(definition.name())
                .jsonPath("$.groupSlug")
                .isEqualTo("original")
                .jsonPath("$.position")
                .isEqualTo(3);
        assertThat(presenter.history(practice)).hasSize(1);
        assertThat(practices.findByWorkspaceIdAndGroupIdOrderByPositionAsc(foreign.getId(), foreignGroup.getId()))
                .extracting(Practice::getSlug, Practice::getPosition)
                .containsExactly(tuple("foreign-practice", 0));
    }

    private void createGroup(String workspaceSlug, String slug) {
        client.post()
                .uri("/workspaces/" + workspaceSlug + "/practice-groups")
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeGroupRequestDTO(slug, slug, null, null, null, null, true))
                .exchange()
                .expectStatus()
                .isCreated();
    }

    private WebTestClient.ResponseSpec updatePractice(String uri, UpdatePracticeRequestDTO request) {
        return client.patch()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange();
    }

    @Test
    @WithAdminUser
    void shouldReturnNotFoundForAForeignWorkspacePracticeAndGroup() {
        var owner = persistUser("admin");
        var local = createWorkspace("wire-local", "Local", "local-org", AccountType.ORG, owner);
        var foreign = createWorkspace("wire-foreign", "Foreign", "foreign-org", AccountType.ORG, owner);
        versions.create(new PracticeVersionService.NewPractice(
                foreign.getId(),
                "foreign-practice",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        client.get()
                .uri("/workspaces/{workspace}/practices/foreign-practice", local.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.get()
                .uri("/workspaces/{workspace}/practice-groups/unknown-foreign-group", local.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldRejectRetiredModeFieldsAndMissingExplicitOverrides() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-invalid", "Invalid", "invalid-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "invalid-definition",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        String uri =
                "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/" + practice.getSlug() + "/feedback-mode";
        for (String body : List.of("{}", "{\"feedbackMode\":null,\"autonomy\":\"AUTOMATIC\"}")) {
            client.patch()
                    .uri(uri)
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody(Void.class);
        }
    }

    @Test
    @WithAdminUser
    void shouldKeepGuidanceValidatorsScopedToTheirContent() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-guidance", "Guidance", "guidance-org", AccountType.ORG, owner);
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "stored-guidance",
                new ItemKind("scm.pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        String uri = "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/" + practice.getSlug() + "/guidance";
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
        client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-None-Match", "W/" + tag)
                .exchange()
                .expectStatus()
                .isNotModified()
                .expectBody(Void.class);
        versions.append(
                practice, DefinitionTestFixtures.rename(DefinitionTestFixtures.definition(), "New display name"), null);
        client.get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .header("If-None-Match", tag)
                .exchange()
                .expectStatus()
                .isNotModified()
                .expectBody(Void.class);
    }

    @Test
    @WithAdminUser
    void shouldMoveAPracticeWithoutChangingItsPinnedVersion() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("wire-move", "Move", "move-org", AccountType.ORG, owner);
        var created = client.post()
                .uri("/workspaces/{workspace}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "move-practice",
                        "scm.pull_request",
                        DefinitionTestFixtures.authoring(DefinitionTestFixtures.definition()),
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(PracticeDTO.class)
                .returnResult()
                .getResponseBody();
        var version = Objects.requireNonNull(created).currentVersion().id();
        client.post()
                .uri("/workspaces/{workspace}/practice-groups", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeGroupRequestDTO(
                        "move-group", "Moved practices", null, null, null, null, true))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
        client.patch()
                .uri("/workspaces/{workspace}/practices/move-practice/group", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new MovePracticeRequestDTO("move-group", 0))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[0].slug")
                .isEqualTo("move-practice")
                .jsonPath("$[0].groupSlug")
                .isEqualTo("move-group")
                .jsonPath("$[0].position")
                .isEqualTo(0)
                .jsonPath("$[0].currentVersion.id")
                .isEqualTo(version);
    }
}
