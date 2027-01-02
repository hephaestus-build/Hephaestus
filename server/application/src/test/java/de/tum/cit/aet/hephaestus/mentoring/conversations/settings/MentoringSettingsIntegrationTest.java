package de.tum.cit.aet.hephaestus.mentoring.conversations.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission;
import de.tum.cit.aet.hephaestus.context.commands.spi.SendPermission.Off;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewPermission;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewsOrganizationController;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class MentoringSettingsIntegrationTest extends BaseIntegrationTest {
    private static final String WORKSPACE = "/mentoring-settings";

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    MentoringPermission permission;

    @Autowired
    ReviewPermission reviews;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    Scenario scenario;
    long workspaceId;
    String admin;
    long slack;
    long github;

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        workspaceId = Objects.requireNonNull(scenario.workspace().getId());
        admin = ReviewIntegrationData.memberToken(scenario);
        slack = WorkFixtures.active(workspaceId, new ItemKind("slack.thread"));
        github = WorkFixtures.active(workspaceId, new ItemKind(ItemKind.GITHUB_REPOSITORY));
    }

    /** Every other test of this database has both on. */
    @AfterEach
    void neverOff() {
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM mentoring_organization");
        PostgreSQLTestContainer.ownerJdbc().update("DELETE FROM review_organization");
    }

    @Test
    void shouldTalkOnlyWhereEachLevelIsOnAndNameTheFirstThatIsOff() {
        assertThat(off(slack, false)).as("a new connection").isEqualTo(Off.CONNECTION);
        assertThat(off(slack, true)).isNull();

        patch(admin, connection(slack), Map.of("sharedConversations", true))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sharedConversations.enabled")
                .isEqualTo(true)
                .jsonPath("$.sharedConversations.offAbove")
                .doesNotExist()
                .jsonPath("$.privateConversations.enabled")
                .isEqualTo(true);
        assertThat(off(slack, false)).isNull();
        assertThat(off(github, false)).as("another connection").isEqualTo(Off.CONNECTION);

        patch(admin, WORKSPACE, Map.of("sharedConversations", false))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.privateConversations")
                .isEqualTo(true);
        assertThat(off(slack, false)).isEqualTo(Off.WORKSPACE);
        assertThat(off(slack, true)).isNull();
        get(admin, connection(slack))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.sharedConversations.enabled")
                .isEqualTo(true)
                .jsonPath("$.sharedConversations.offAbove")
                .isEqualTo("WORKSPACE");

        organization(false).expectStatus().isOk().expectBody(Void.class);
        assertThat(off(slack, false)).isEqualTo(Off.ORGANIZATION);
        assertThat(off(slack, true)).isEqualTo(Off.ORGANIZATION);
        get(admin, WORKSPACE)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.offForOrganization")
                .isEqualTo(true)
                .jsonPath("$.sharedConversations")
                .isEqualTo(false)
                .jsonPath("$.privateConversations")
                .isEqualTo(true);
    }

    @Test
    void shouldCountEachTimeALevelWentOffAndNoRepeatedChange() {
        patch(admin, connection(slack), Map.of("sharedConversations", true))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        long shared = ask(slack, false).timesOff();
        long direct = ask(slack, true).timesOff();

        for (boolean enabled : new boolean[] {false, false, true})
            for (String path : new String[] {WORKSPACE, connection(slack)})
                patch(admin, path, Map.of("sharedConversations", enabled))
                        .expectStatus()
                        .isOk()
                        .expectBody(Void.class);
        for (boolean enabled : new boolean[] {false, false, true})
            organization(enabled).expectStatus().isOk().expectBody(Void.class);

        AuditedRequestCheck.acceptUnchanged(MentoringOrganizationController.class, "update");
        assertThat(ask(slack, false)).isEqualTo(new SendPermission.Answer(null, shared + 3));
        assertThat(ask(slack, true)).isEqualTo(new SendPermission.Answer(null, direct + 1));
    }

    /** A send reads the switches and records its start in one transaction. */
    @Test
    void shouldTurnConversationsOffOnlyAfterASendThatReadTheSwitches() {
        var message = new SendPermission.Message(workspaceId, slack, true, false);
        var change = new TransactionTemplate(transactions).execute(send -> {
            assertThat(permission.hold(message).off()).isNull();
            var off =
                    CompletableFuture.supplyAsync(() -> patch(admin, WORKSPACE, Map.of("privateConversations", false)));
            await().atMost(Duration.ofSeconds(10))
                    .pollInSameThread()
                    .until(() -> Boolean.TRUE.equals(jdbc.queryForObject("""
                            SELECT EXISTS (SELECT FROM pg_locks
                            WHERE NOT granted AND pg_backend_pid() = ANY (pg_blocking_pids(pid)))
                            """, Boolean.class)));
            assertThat(permission.ask(message).off()).isNull();
            return off;
        });

        Objects.requireNonNull(change).join().expectStatus().isOk().expectBody(Void.class);
        assertThat(permission.ask(message).off()).isEqualTo(Off.WORKSPACE);
    }

    @Test
    void shouldLetAMemberReadAndOnlyAnAdminOfThisWorkspaceChange() {
        String member = "mock-jwt-member-" + data.member(workspaceId).getId();
        String stranger = ReviewIntegrationData.memberToken(data.inAnotherWorkspace(scenario));
        for (String path : new String[] {WORKSPACE, connection(slack)}) {
            get(member, path).expectStatus().isOk().expectBody(Void.class);
            patch(member, path, Map.of("privateConversations", false))
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            // An admin of another workspace gets the answer of a workspace that does not exist.
            get(stranger, path).expectStatus().isNotFound().expectBody(Void.class);
            patch(stranger, path, Map.of("privateConversations", false))
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(off(slack, true)).isNull();
    }

    @Test
    void shouldRefuseAConnectionOfAnotherWorkspaceAndASwitchThatTheToolDoesNotHave() {
        long other = Objects.requireNonNull(
                data.inAnotherWorkspace(scenario).workspace().getId());
        long foreign = WorkFixtures.active(other, new ItemKind("slack.thread"));
        patch(admin, connection(foreign), Map.of("privateConversations", false))
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        patch(admin, connection(github), Map.of("privateConversations", false))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(admin, connection(github))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.privateConversations")
                .doesNotExist();
        assertThat(permission
                        .ask(new SendPermission.Message(workspaceId, foreign, true, false))
                        .off())
                .as("a connection that the workspace does not have")
                .isEqualTo(Off.CONNECTION);
    }

    @ParameterizedTest
    @CsvSource({"mentoring, MENTORING_CHANGED", "reviews, REVIEWS_CHANGED"})
    void shouldAskForARecentSignInOnlyToTurnTheOrganizationOnAndRecordEachChange(String what, String event) {
        long organizationAdmin = Objects.requireNonNull(data.member(workspaceId).getId());
        jdbc.update("UPDATE account SET organization_admin = TRUE WHERE id=?", organizationAdmin);
        String stale = "mock-jwt-stale-organization-admin-" + organizationAdmin;
        String fresh = "mock-jwt-organization-admin-" + organizationAdmin;
        put(admin, what, false).expectStatus().isForbidden().expectBody(Void.class);
        put(stale, what, false).expectStatus().isOk().expectBody(Void.class);
        put(stale, what, true)
                .expectStatus()
                .isForbidden()
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo(ProblemType.STEP_UP_REQUIRED.uri().toString());
        assertThat(ask(slack, true, what.equals("reviews")).off())
                .isEqualTo(what.equals("reviews") ? Off.REVIEWS : Off.ORGANIZATION);
        put(fresh, what, true).expectStatus().isOk().expectBody(Void.class);
        put(fresh, what, true).expectStatus().isOk().expectBody(Void.class);

        assertThat(ask(slack, true, true).off()).isNull();
        assertThat(jdbc.queryForList("""
                        SELECT CAST(details AS jsonb) ->> 'enabled' FROM auth_event
                        WHERE event_type = ? AND acting_account_id = ? AND result = 'SUCCESS' ORDER BY id
                        """, String.class, event, organizationAdmin))
                .as("the repeated change has no event")
                .containsExactly("false", "true");
        AuditedRequestCheck.acceptUnchanged(
                what.equals("reviews") ? ReviewsOrganizationController.class : MentoringOrganizationController.class,
                "update");
    }

    private WebTestClient.ResponseSpec organization(boolean enabled) {
        long organizationAdmin = Objects.requireNonNull(data.member(workspaceId).getId());
        jdbc.update("UPDATE account SET organization_admin = TRUE WHERE id=?", organizationAdmin);
        return put("mock-jwt-organization-admin-" + organizationAdmin, "mentoring", enabled);
    }

    private WebTestClient.ResponseSpec put(String token, String what, boolean enabled) {
        return http.put()
                .uri("/admin/settings/" + what)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("enabled", enabled))
                .exchange();
    }

    private SendPermission.Answer ask(long connection, boolean direct) {
        return ask(connection, direct, false);
    }

    private SendPermission.Answer ask(long connection, boolean direct, boolean findings) {
        var message = new SendPermission.Message(workspaceId, connection, direct, findings);
        return permission.ask(message).and(reviews.ask(message));
    }

    private @Nullable Off off(long connection, boolean direct) {
        return ask(connection, direct).off();
    }

    private static String connection(long id) {
        return "/connections/" + id + "/conversations";
    }

    private WebTestClient.ResponseSpec get(String token, String settings) {
        return http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + settings)
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private WebTestClient.ResponseSpec patch(String token, String settings, Map<String, ?> change) {
        return http.method(HttpMethod.PATCH)
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + settings)
                .headers(h -> h.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(change)
                .exchange();
    }
}
