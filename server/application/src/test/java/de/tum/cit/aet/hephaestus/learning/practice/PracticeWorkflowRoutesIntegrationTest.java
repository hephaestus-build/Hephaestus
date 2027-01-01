package de.tum.cit.aet.hephaestus.learning.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.practice.dto.PracticeDraftDTO;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.test.web.reactive.server.WebTestClient.ResponseSpec;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The routes behind the workflow of a practice: read it, save a draft, publish it, use it and go back. */
class PracticeWorkflowRoutesIntegrationTest extends BaseIntegrationTest {
    private static final ItemKind KIND = new ItemKind("github.pull_request");
    private static final PracticeDefinition DEFINITION = DefinitionTestFixtures.definition();

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    RuntimeClient runtimeClient;

    @Autowired
    PracticeFiles files;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeRepository practices;

    @Autowired
    WebTestClient http;

    Scenario scenario;
    String slug;
    String first;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        slug = scenario.practice().getSlug();
        first = id(slug);
        doReturn(JsonMapper.shared().readTree("{\"graph\":{\"name\":\"Hand-off\",\"roles\":{}},\"dependencies\":[]}"))
                .when(runtimeClient)
                .compile(anyLong(), anyLong(), anyString(), anyString(), any(), any());
    }

    @Test
    void shouldSaveAPackageForTwoPracticesPublishThemUseThemAndGoBack() {
        share("says-how-to-verify", "verify");
        String other = id("says-how-to-verify");
        assertThat(id(slug)).isEqualTo(first);

        var saved = drafts(save(shared("says-how-to-verify", other)));
        assertThat(saved).extracting(PracticeDraftDTO::slug).containsExactly(slug, "says-how-to-verify");
        String second = saved.getFirst().versionId();
        String otherSecond = saved.getLast().versionId();

        workflow("")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.expectedVersionId")
                .isEqualTo(first)
                .jsonPath("$.current.status.state")
                .isEqualTo("IN_USE")
                .jsonPath("$.current.status.workflow.kind")
                .isEqualTo("STANDARD")
                .jsonPath("$.candidate.id")
                .isEqualTo(second)
                .jsonPath("$.candidate.status.state")
                .isEqualTo("DRAFT")
                .jsonPath("$.candidate.status.testState")
                .isEqualTo("NOT_TESTED")
                .jsonPath("$.candidate.status.needsExpectation")
                .isEqualTo(true)
                .jsonPath("$.candidate.status.workflow.workflowPackage.practiceKey")
                .isEqualTo(slug)
                .jsonPath("$.previousUse")
                .doesNotExist()
                .jsonPath("$.changedFields[*].field")
                .isEqualTo(List.of("WORKFLOW"))
                .jsonPath("$.choices[*].practiceKey")
                .isEqualTo(List.of(slug))
                .jsonPath("$.targets[*].practiceSlug")
                .isEqualTo(List.of(slug, "says-how-to-verify"))
                .jsonPath("$.targets[1].before.id")
                .isEqualTo(other)
                .jsonPath("$.targets[1].after.id")
                .isEqualTo(otherSecond);

        post("publish", targets(target(slug, first, second)))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.errors.expectation")
                .exists()
                .jsonPath("$.practiceSlug")
                .isEqualTo(slug);
        var answered = targets(answered(slug, first, second), answered("says-how-to-verify", other, otherSecond));
        post("publish", answered)
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_CHANGE_REFUSED.uri().toString())
                .jsonPath("$.label.code")
                .isEqualTo("practice-change.refused.not-tested");
        use(targets(target(slug, first, second)))
                .expectStatus()
                .isEqualTo(422)
                .expectBody()
                .jsonPath("$.label.code")
                .isEqualTo("practice-change.refused.not-published");
        post("publish", untested(answered))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].testState")
                .isEqualTo(List.of("NOT_TESTED", "NOT_TESTED"))
                .jsonPath("$[*].expectation")
                .isEqualTo(List.of("SAME", "SAME"));
        AuditedRequestCheck.acceptBulk(PracticeDraftController.class, "publish", 2);
        assertThat(id(slug)).isEqualTo(first);

        use(targets(target(slug, first, second), target("says-how-to-verify", other, otherSecond)))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].currentVersion.id")
                .isEqualTo(List.of(second, otherSecond));
        AuditedRequestCheck.acceptBulk(PracticeWorkflowController.class, "use", 2);
        workflow("")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.candidate")
                .doesNotExist()
                .jsonPath("$.current.status.workflow.kind")
                .isEqualTo("PACKAGE")
                .jsonPath("$.previousUse.id")
                .isEqualTo(first)
                .jsonPath("$.previousUse.status.state")
                .isEqualTo("PUBLISHED");
        use(targets(target(slug, second, first))).expectStatus().isOk().expectBody(Void.class);
        assertThat(id(slug)).isEqualTo(first);
    }

    @Test
    void shouldSaveInstructionsOnTopOfTheVersionThatTheAdminSaw() {
        String draft = versionId(save(Map.of("expectedVersionId", first, "files", folder("Read once."))));
        String standard = versionId(
                save(Map.of("expectedVersionId", first, "baseVersionId", draft, "instructions", "Name the epic.")));

        workflow("?versionId=" + standard)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.standardInstructions")
                .isEqualTo("Name the epic.")
                .jsonPath("$.changedFields[0].field")
                .isEqualTo("CRITERIA")
                .jsonPath("$.changedFields[0].before")
                .isEqualTo(DEFINITION.criteria())
                .jsonPath("$.changedFields[0].after")
                .isEqualTo("Name the epic.")
                .jsonPath("$.candidate.status.workflow.kind")
                .isEqualTo("STANDARD");
        String choice = workflowVersionId(draft);
        String chosen = versionId(save(Map.of(
                "expectedVersionId", first, "workflow", Map.of("workflowVersionId", choice, "practiceKey", "verify"))));
        workflow("?versionId=" + chosen)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.candidate.status.workflow.workflowPackage.practiceKey")
                .isEqualTo("verify")
                .jsonPath("$.standardInstructions")
                .isEqualTo(DEFINITION.criteria());

        save(Map.of("expectedVersionId", first)).expectStatus().isBadRequest().expectBody(Void.class);
        save(Map.of("expectedVersionId", first, "instructions", "x", "files", folder("Read once.")))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldReplaceANewerDraftOnlyWhenTheAdminNamesIt() {
        versionId(save(Map.of("expectedVersionId", first, "files", folder("Read once."))));
        var draft = opened();

        save(Map.of("expectedVersionId", first, "files", folder("Read twice.")))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("This workflow has a newer draft. Open the draft before you replace it.");
        assertThat(opened()).isEqualTo(draft);

        var base = Map.of(
                "expectedVersion", draft.path("draft").asString(),
                "draftRevision", draft.path("draftRevision").asLong(),
                "practices", draft.path("practices"));
        var edit = Map.of("expectedVersionId", first, "files", folder("Read twice."), "workflowBase", base);
        versionId(save(edit));
        assertThat(opened().path("files").path("workflow.ts").asString()).contains("Read twice.");
        save(Map.of("expectedVersionId", first, "files", folder("Read again."), "workflowBase", base))
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);
    }

    @Test
    void shouldTakeAFolderWithoutABaseWhenThePracticeUsesTheDraft() {
        String second = versionId(save(Map.of("expectedVersionId", first, "files", folder("Read once."))));
        post("publish", untested(targets(answered(slug, first, second))))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        use(targets(target(slug, first, second))).expectStatus().isOk().expectBody(Void.class);

        versionId(save(Map.of("expectedVersionId", second, "files", folder("Read twice."))));

        assertThat(opened().path("files").path("workflow.ts").asString()).contains("Read twice.");
    }

    private JsonNode opened() {
        return Objects.requireNonNull(
                send(HttpMethod.POST, root() + "/calibration/workflow", token(), Map.of("workflow", slug))
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody());
    }

    @Test
    void shouldNameEachPracticeThatSomebodyChanged() {
        String second = versionId(save(Map.of("expectedVersionId", first, "instructions", "Name the issue.")));
        post("publish", untested(targets(answered(slug, first, second))))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        use(targets(target(slug, first, second))).expectStatus().isOk().expectBody(Void.class);

        for (var stale : List.of(
                save(Map.of("expectedVersionId", first, "instructions", "Name the epic.")),
                use(targets(target(slug, first, first)))))
            stale.expectStatus()
                    .isEqualTo(409)
                    .expectBody()
                    .jsonPath("$.type")
                    .isEqualTo(ProblemType.PRACTICE_VERSION_CHANGED.uri().toString())
                    .jsonPath("$.conflicts[0].practiceSlug")
                    .isEqualTo(slug)
                    .jsonPath("$.conflicts[0].currentVersionId")
                    .isEqualTo(second)
                    .jsonPath("$.conflicts[0].by.displayName")
                    .exists()
                    .jsonPath("$.conflicts[0].changed[0].after")
                    .isEqualTo("Name the issue.");
        String third = versionId(save(Map.of("expectedVersionId", second, "instructions", "Name the epic.")));
        post("publish", targets(answered(slug, first, third)))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.conflicts[0].currentVersionId")
                .isEqualTo(second);
    }

    @Test
    void shouldNameTheSizeAndTheMissingVersionOfASave() {
        var folder = new HashMap<>(folder("Read once."));
        folder.put("guide.md", "x".repeat(700 * 1024));
        folder.put("visual.svg", "x".repeat(100 * 1024));
        save(Map.of("expectedVersionId", first, "files", folder))
                .expectStatus()
                .isEqualTo(413)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.PRACTICE_TOO_LARGE.uri().toString())
                .jsonPath("$.limitBytes")
                .isEqualTo(PracticeFiles.MAX_BYTES)
                .jsonPath("$.largestFiles[0].path")
                .isEqualTo("guide.md");
        for (var body : List.of(Map.of("files", folder("Read once.")), Map.of("instructions", "Name the issue.")))
            save(body)
                    .expectStatus()
                    .isBadRequest()
                    .expectBody()
                    .jsonPath("$.errors.expectedVersionId")
                    .exists();
    }

    @Test
    void shouldListAPublishedVersionInTheHistoryBeforeItsFirstUse() {
        String second = versionId(save(Map.of("expectedVersionId", first, "instructions", "Name the issue.")));
        post("publish", untested(targets(answered(slug, first, second))))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        save(Map.of("expectedVersionId", first, "instructions", "Name the epic."))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        http.get()
                .uri(root() + "/practices/" + slug + "/versions")
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[*].id")
                .isEqualTo(List.of(second, first))
                .jsonPath("$[*].status.state")
                .isEqualTo(List.of("PUBLISHED", "IN_USE"))
                .jsonPath("$[0].changed")
                .isEqualTo(List.of("CRITERIA"));
    }

    @Test
    void shouldRefuseToShareAPackageWithAPracticeThatDoesNotUseIt() {
        share("says-how-to-verify", "verify", "other-hand-off");
        String other = id("says-how-to-verify");

        save(shared("says-how-to-verify", other))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("The practice says-how-to-verify does not use this workflow package.");
        workflow("").expectStatus().isOk().expectBody().jsonPath("$.candidate").doesNotExist();
    }

    @Test
    void shouldNotFindAPracticeOrAPackageOfAnotherWorkspace() {
        var own = scenario;
        scenario = data.scenario();
        share("only-theirs", "verify");
        String theirs = id("only-theirs");
        long theirPackage = Objects.requireNonNull(
                        current("only-theirs").getCurrentVersion().getWorkflow())
                .workflowVersionId();
        scenario = own;

        save(shared("only-theirs", theirs)).expectStatus().isNotFound().expectBody(Void.class);
        save(Map.of(
                        "expectedVersionId",
                        first,
                        "workflow",
                        Map.of("workflowVersionId", Long.toString(theirPackage), "practiceKey", "verify")))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Choose a workflow of this workspace.");
        workflow("").expectStatus().isOk().expectBody().jsonPath("$.candidate").doesNotExist();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/practice-drafts/no-such-practice/publish", "/practices/no-such-practice/use"})
    void shouldNotFindAnUnknownPracticeInThePathWhenTheTargetsAreKnown(String route) {
        String second = versionId(save(Map.of("expectedVersionId", first, "instructions", "Name the issue.")));
        var target = route.endsWith("/use") ? target(slug, first, first) : answered(slug, first, second);

        send(HttpMethod.POST, root() + route, token(), targets(target))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        workflow("")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.candidate.status.state")
                .isEqualTo("DRAFT");
    }

    enum Route {
        READ,
        SAVE,
        PUBLISH,
        USE
    }

    /** The person is an admin of their own workspace, so only the workspace and the role in it decide. */
    @ParameterizedTest
    @EnumSource(Route.class)
    void shouldServeOnlyAnAdminOfTheWorkspaceAndOnlyItsOwnPractices(Route route) {
        var stranger = data.scenario();
        String foreign = Objects.requireNonNull(
                        stranger.practice().getCurrentVersion().getId())
                .toString();
        var member = data.member(scenario.workspace().getId());

        assertThat(status(call(route, root(), "mock-jwt-member-" + member.getId(), slug, first)))
                .isEqualTo(403);
        assertThat(status(call(route, root(), ReviewIntegrationData.memberToken(stranger), slug, first)))
                .isIn(403, 404);
        assertThat(status(call(route, root(), token(), "no-such-practice", first)))
                .isEqualTo(404);
        call(route, root(), token(), slug, foreign)
                .expectStatus()
                .value(status -> assertThat(status).isIn(404, 409))
                .expectBody(String.class)
                .value(body -> assertThat(body)
                        .doesNotContain(stranger.workspace().getWorkspaceSlug())
                        .doesNotContain("Explain the change and its purpose."));
        assertThat(id(slug)).isEqualTo(first);
    }

    private ResponseSpec call(Route route, String root, String token, String practice, String version) {
        var target = targets(answered(practice, version, version));
        return switch (route) {
            case READ ->
                http.get()
                        .uri(root + "/practices/" + practice + "/workflow?versionId=" + version)
                        .headers(h -> h.setBearerAuth(token))
                        .exchange();
            case SAVE ->
                send(
                        HttpMethod.PUT,
                        root + "/practice-drafts/" + practice,
                        token,
                        Map.of("expectedVersionId", version, "instructions", "Name the epic."));
            case PUBLISH -> send(HttpMethod.POST, root + "/practice-drafts/" + practice + "/publish", token, target);
            case USE ->
                send(
                        HttpMethod.POST,
                        root + "/practices/" + practice + "/use",
                        token,
                        targets(target(practice, version, version)));
        };
    }

    private static int status(ResponseSpec answer) {
        return answer.expectBody(Void.class).returnResult().getStatus().value();
    }

    private ResponseSpec send(HttpMethod method, String uri, String token, Object body) {
        return http.method(method)
                .uri(uri)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange();
    }

    private ResponseSpec workflow(String query) {
        return http.get()
                .uri(root() + "/practices/" + slug + "/workflow" + query)
                .headers(h -> h.setBearerAuth(token()))
                .exchange();
    }

    private ResponseSpec save(Object body) {
        return send(HttpMethod.PUT, root() + "/practice-drafts/" + slug, token(), body);
    }

    private ResponseSpec post(String route, Object body) {
        return send(HttpMethod.POST, root() + "/practice-drafts/" + slug + "/" + route, token(), body);
    }

    private ResponseSpec use(Object body) {
        return send(HttpMethod.POST, root() + "/practices/" + slug + "/use", token(), body);
    }

    private static String versionId(ResponseSpec saved) {
        return drafts(saved).getFirst().versionId();
    }

    private static List<PracticeDraftDTO> drafts(ResponseSpec saved) {
        return Objects.requireNonNull(saved.expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<List<PracticeDraftDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private String workflowVersionId(String draft) {
        return Objects.requireNonNull(workflow("?versionId=" + draft)
                        .expectStatus()
                        .isOk()
                        .expectBody(JsonNode.class)
                        .returnResult()
                        .getResponseBody())
                .path("candidate")
                .path("status")
                .path("workflow")
                .path("workflowPackage")
                .path("workflowVersionId")
                .asString();
    }

    private static Map<String, Object> targets(Object... targets) {
        return Map.of("targets", List.of(targets));
    }

    private static Map<String, Object> untested(Map<String, Object> selection) {
        var confirmed = new HashMap<>(selection);
        confirmed.put("confirmNotTested", true);
        return confirmed;
    }

    private static Map<String, Object> target(String practice, String expected, String version) {
        return Map.of("practiceSlug", practice, "expectedVersionId", expected, "versionId", version);
    }

    private static Map<String, Object> answered(String practice, String expected, String version) {
        var target = new HashMap<>(target(practice, expected, version));
        target.put("expectation", "SAME");
        target.put("reason", "The example was wrong.");
        return target;
    }

    /** The folder of the scenario's definition with a package that checks two practices. */
    private Map<String, String> folder(String prompt) {
        return files.write(
                new CatalogPracticeDocument(
                        PracticeKind.of(KIND),
                        null,
                        versions.definitionOf(current(slug).getCurrentVersion())),
                new FolderWorkflow(slug, slug, DefinitionTestFixtures.workflowFiles(prompt)));
    }

    @Autowired
    WorkflowVersionService packages;

    /** A save of the package for the scenario's practice and another one. */
    private Map<String, Object> shared(String practice, String expected) {
        return Map.of(
                "expectedVersionId",
                first,
                "files",
                folder("Read twice."),
                "shared",
                List.of(Map.of("practiceSlug", practice, "expectedVersionId", expected)));
    }

    /** Another practice of the workspace that uses an earlier version of the same package. */
    private void share(String practice, String key) {
        share(practice, key, slug);
    }

    private void share(String practice, String key, String packageKey) {
        long workspace = scenario.workspace().getId();
        var created = versions.create(new PracticeVersionService.NewPractice(
                workspace, practice, PracticeKind.of(KIND), DEFINITION, null, 1, null));
        long workflow = packages.save(workspace, packageKey, DefinitionTestFixtures.workflowFiles("Read once."), null);
        versions.appendWithWorkflow(created, DEFINITION, new WorkflowPin(workflow, key), null);
    }

    private Practice current(String practice) {
        return practices
                .findWithDraftsByWorkspaceIdAndSlug(scenario.workspace().getId(), practice)
                .orElseThrow();
    }

    private String id(String practice) {
        return Objects.requireNonNull(current(practice).getCurrentVersion().getId())
                .toString();
    }

    private String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    private String token() {
        return ReviewIntegrationData.memberToken(scenario);
    }
}
