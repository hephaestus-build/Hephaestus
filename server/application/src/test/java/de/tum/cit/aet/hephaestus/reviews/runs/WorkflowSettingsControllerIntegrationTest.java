package de.tum.cit.aet.hephaestus.reviews.runs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.PublishedCriteria;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class WorkflowSettingsControllerIntegrationTest extends BaseIntegrationTest {
    private static final String WORKFLOW = "clear-words";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private PublishedCriteria published;

    @Autowired
    private WorkflowsInUse inUse;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private WebTestClient http;

    /** The rows of a Workflow open for one workspace only, and the owner of the tables reads them all. */
    private final JdbcClient rows = JdbcClient.create(PostgreSQLTestContainer.ownerJdbc());

    private Scenario scenario;
    private long workspace;
    private long version;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        workspace = Objects.requireNonNull(scenario.workspace().getId());
        version = published
                .use(
                        workspace,
                        PublishedCriteria.InUse.builder()
                                .workflow(WORKFLOW)
                                .item("pull_request")
                                .events(List.of("opened", "merged"))
                                .build())
                .version();
    }

    @Test
    void shouldTurnOnTheVersionThatWasOnWhenTheAdminTurnedItOff() {
        var before = Instant.now();
        change(Map.of("on", false))
                .jsonPath("$.on")
                .isEqualTo(false)
                .jsonPath("$.turnedOffAt")
                .exists();
        assertThat(running()).isEmpty();
        // An admin tries a newer version meanwhile. It was never in use.
        rows.sql("""
                INSERT INTO workflow_version(workspace_id,workflow_key,version,digest,files,runtime_package,created_at)
                SELECT workspace_id,workflow_key,version+1,repeat('b',64),files,runtime_package,now()
                FROM workflow_version WHERE id=:version
                """).param("version", version).update();

        change(Map.of("on", true)).jsonPath("$.on").isEqualTo(true);

        assertThat(running()).singleElement().satisfies(workflow -> {
            assertThat(workflow.versionId()).isEqualTo(version);
            assertThat(workflow.wasOffSince(before))
                    .as("a review from before it was off owes nothing")
                    .isTrue();
        });
    }

    @Test
    void shouldStartOnlyAtTheEventsThatTheAdminLeftOnAndTakeThemBack() {
        change(Map.of("events", List.of("merged")))
                .jsonPath("$.events[?(@.event=='opened')].on")
                .isEqualTo(false)
                .jsonPath("$.events[?(@.event=='merged')].on")
                .isEqualTo(true);
        assertThat(running())
                .singleElement()
                .satisfies(workflow -> assertThat(workflow.events()).containsExactly("merged"));

        change(Map.of("events", List.of("opened", "merged")));
        assertThat(running())
                .singleElement()
                .satisfies(workflow -> assertThat(workflow.events()).containsExactlyInAnyOrder("opened", "merged"));
    }

    @Test
    void shouldRefuseAnEventThatTheWorkflowDoesNotNameAndKeepTheOthers() {
        send(HttpMethod.PATCH, "/" + WORKFLOW, admin(), Map.of("on", false, "events", List.of("archived")))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(running())
                .singleElement()
                .satisfies(workflow -> assertThat(workflow.events()).hasSize(2));
    }

    @Test
    void shouldRecordWhoChangedWhatOnlyWhenSomethingChanged() {
        change(Map.of("on", true));
        assertThat(audited()).isEmpty();

        change(Map.of("on", false));
        assertThat(audited()).containsExactly("UPDATED " + scenario.account().getId());
    }

    @Test
    void shouldRefuseAMemberAndAWorkflowOfAnotherWorkspace() {
        var member = "mock-jwt-member-" + data.member(workspace).getId();
        send(HttpMethod.GET, "", member, null).expectStatus().isForbidden().expectBody(Void.class);
        send(HttpMethod.PATCH, "/" + WORKFLOW, member, Map.of("on", false))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        var other = data.inAnotherWorkspace(scenario);
        published.use(
                Objects.requireNonNull(other.workspace().getId()),
                PublishedCriteria.InUse.builder()
                        .workflow("other-words")
                        .item("pull_request")
                        .build());

        send(HttpMethod.PATCH, "/other-words", admin(), Map.of("on", false))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        send(HttpMethod.GET, "", admin(), null)
                .expectBody()
                .jsonPath("$[?(@.key=='%s')]".formatted(WORKFLOW))
                .isNotEmpty()
                .jsonPath("$[?(@.key=='other-words')]")
                .isEmpty();
        assertThat(running()).hasSize(1);
    }

    private List<String> audited() {
        return rows.sql("""
                SELECT action||' '||coalesce(actor_account_id::text,'') FROM config_audit_event
                WHERE workspace_id=:workspace AND entity_type='REVIEW_WORKFLOW' AND entity_id=:workflow
                """)
                .param("workspace", workspace)
                .param("workflow", WORKFLOW)
                .query((row, _) -> row.getString(1))
                .list();
    }

    private List<WorkflowInUse> running() {
        return Objects.requireNonNull(transactions.execute(status -> inUse.all(workspace).stream()
                .filter(one -> one.key().equals(WORKFLOW))
                .toList()));
    }

    private WebTestClient.BodyContentSpec change(Map<String, Object> change) {
        return send(HttpMethod.PATCH, "/" + WORKFLOW, admin(), change)
                .expectStatus()
                .isOk()
                .expectBody();
    }

    private String admin() {
        return ReviewIntegrationData.memberToken(scenario);
    }

    private WebTestClient.ResponseSpec send(HttpMethod method, String path, String token, @Nullable Object body) {
        var request = http.method(method)
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/workflows" + path)
                .headers(headers -> headers.setBearerAuth(token));
        return body == null
                ? request.exchange()
                : request.contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange();
    }
}
