package de.tum.cit.aet.hephaestus.accounts.operator;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.operator.OperatorStatementAdminController.OperatorStatementSettingsDTO;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Who may change who runs the server, what they may save, and what the change records (#4958, rows P1 to P10). */
class OperatorStatementWriteIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String URI = "/admin/settings/operator";

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OperatorStatementService service;

    private long adminId;

    @BeforeEach
    void anInstanceAdmin() {
        adminId = Objects.requireNonNull(persistInstanceAdmin("Operator admin").getId());
    }

    @Test
    void shouldRefuseEveryoneButAnInstanceAdmin() {
        long memberId = Objects.requireNonNull(persistAccount("Plain member").getId());
        long ownerId = Objects.requireNonNull(persistAccount("Workspace owner").getId());
        Workspace workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("operator-owner"));
        jdbc.update(
                "INSERT INTO membership (workspace_id, account_id, role, role_source) VALUES (?, ?, 'OWNER', 'PERSON')",
                workspace.getId(),
                ownerId);

        put(null, "\"none\"", statement("Example University", null, true, null))
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        for (long accountId : new long[] {memberId, ownerId}) {
            put("mock-jwt-member-" + accountId, "\"none\"", statement("Example University", null, true, null))
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }

        assertThat(jdbc.queryForObject("SELECT count(*) FROM operator_statement WHERE id = 1", Long.class))
                .isZero();
    }

    @Test
    void shouldInsertTheRowOnTheFirstSaveAndLeaveTheOtherSettingsAlone() {
        OperatorStatementSettingsDTO initial = get();
        assertThat(initial).isEqualTo(new OperatorStatementSettingsDTO(null, null, false, null, "\"none\""));

        OperatorStatementSettingsDTO saved = save(
                initial.etag(),
                statement(" Example University ", "https://example.org/operator", true, "Ask the counselling service"));

        assertThat(saved.name()).isEqualTo("Example University");
        assertThat(saved.notEmployer()).isTrue();
        assertThat(saved.etag()).isNotEqualTo(initial.etag());
        assertThat(SilentModeRows.exists(jdbc)).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM public_usage_policy WHERE id = 1", Long.class))
                .isZero();
    }

    @Test
    void shouldRecordOneEventWithTheOldAndNewDeclarationAndNoneForAnUnchangedSave() {
        OperatorStatementSettingsDTO declared = save(get().etag(), statement("Example University", null, true, null));

        OperatorStatementSettingsDTO withdrawn =
                save(declared.etag(), statement("Example University", null, false, null));
        save(withdrawn.etag(), statement("Example University", null, false, null));
        AuditedRequestCheck.acceptUnchanged(OperatorStatementAdminController.class, "update");

        assertThat(events())
                .containsExactly(
                        "{\"previousNotEmployer\":false,\"notEmployer\":true}",
                        "{\"previousNotEmployer\":true,\"notEmployer\":false}");
        assertThat(get().etag()).isEqualTo(withdrawn.etag());
    }

    @Test
    void shouldClearATextThatIsNullOrBlank() {
        OperatorStatementSettingsDTO saved =
                save(get().etag(), statement("Example University", "https://example.org/operator", false, "Help text"));

        OperatorStatementSettingsDTO cleared = save(saved.etag(), statement("  ", null, false, "\n"));

        assertThat(cleared).isEqualTo(new OperatorStatementSettingsDTO(null, null, false, null, cleared.etag()));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ftp://example.org/statement",
                "example.org/statement",
                "https:///statement",
                "https://someone:secret@example.org/statement",
                "javascript:alert(1)",
                "https://exa mple.org",
            })
    void shouldRefuseAStatementUrlThatIsNotAWebAddress(String url) {
        put(admin(), get().etag(), statement("Example University", url, false, null))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .value(detail -> assertThat((String) detail).contains("statement URL"));

        assertThat(get().statementUrl()).isNull();
    }

    @Test
    void shouldRefuseTheDeclarationWithoutANameAfterTrimmingIt() {
        put(admin(), get().etag(), statement("   ", null, true, null))
                .expectStatus()
                .isBadRequest()
                .expectBody()
                .jsonPath("$.detail")
                .value(detail -> assertThat((String) detail).contains("who runs this server"));

        assertThat(get().notEmployer()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"name", "statementUrl", "notEmployer", "supportResources"})
    void shouldRefuseABodyWithoutEveryKey(String missing) {
        ObjectNode body = statement("Example University", null, false, null);
        body.remove(missing);

        put(admin(), get().etag(), body).expectStatus().isBadRequest().expectBody(Void.class);
    }

    @Test
    void shouldRefuseANullDeclaration() {
        put(admin(), get().etag(), statement("Example University", null, null, null))
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRequireTheCurrentRevision() {
        OperatorStatementSettingsDTO initial = get();
        save(initial.etag(), statement("Example University", null, true, null));

        put(admin(), null, statement("Example University", null, false, null))
                .expectStatus()
                .isEqualTo(428)
                .expectBody(Void.class);
        put(admin(), initial.etag(), statement("Example University", null, false, null))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);

        assertThat(get().notEmployer()).isTrue();
    }

    /** A counter would give the first change after a restore the tag of the change that the restore took away. */
    @Test
    void shouldRefuseAFormLoadedFromAChangeThatARestoreTookAway() {
        OperatorStatementSettingsDTO inBackup = save(get().etag(), statement("Example University", null, true, null));
        UUID revision = jdbc.queryForObject("SELECT revision FROM operator_statement WHERE id = 1", UUID.class);
        OperatorStatementSettingsDTO lost = save(inBackup.etag(), statement("Lost University", null, true, null));

        jdbc.update("UPDATE operator_statement SET name = 'Example University', revision = ? WHERE id = 1", revision);
        save(inBackup.etag(), statement("New University", null, true, null));

        put(admin(), lost.etag(), statement("Lost University", null, false, null))
                .expectStatus()
                .isEqualTo(412)
                .expectBody(Void.class);
        assertThat(get().name()).isEqualTo("New University");
    }

    /** The second save has read the statement before the first one commits. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRefuseTheSecondOfTwoSavesAtTheSameTime(boolean rowExists) throws Exception {
        if (rowExists) save(get().etag(), statement("Example University", null, false, null));
        String read = get().etag();
        int eventsBefore = events().size();
        long otherId =
                Objects.requireNonNull(persistInstanceAdmin("Other admin").getId());
        var first = HeldTransaction.holdIn(transactions, jdbc, () -> {
            actAs(adminId);
            service.update(
                    new OperatorStatementService.Change("First University", null, true, null),
                    EntityTagPrecondition.parse(read));
        });

        var second = CompletableFuture.supplyAsync(
                () -> put("mock-jwt-admin-" + otherId, read, statement("Second University", null, true, null))
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value());
        first.commitAfter(second);

        assertThat(second.get()).isEqualTo(412);
        assertThat(get().name()).isEqualTo("First University");
        assertThat(events()).hasSize(eventsBefore + 1);
        assertThat(eventsOf(otherId)).isEmpty();
    }

    @Test
    void shouldSaveAFormLoadedBeforeAnotherAdminChangedThePublicUsagePage() {
        OperatorStatementSettingsDTO loaded = save(get().etag(), statement("Example University", null, false, null));
        jdbc.update("INSERT INTO public_usage_policy (id, public_usage_allowed, version) VALUES (1, TRUE, 3)");

        save(loaded.etag(), statement("Example University", null, true, null));

        assertThat(jdbc.queryForObject(
                        "SELECT public_usage_allowed AND version = 3 FROM public_usage_policy", Boolean.class))
                .isTrue();
    }

    /** Signs the admin in on the calling thread, which ends with its transaction. */
    private static void actAs(long accountId) {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(String.valueOf(accountId))
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
    }

    private List<@Nullable String> events() {
        return eventsOf(adminId);
    }

    private List<@Nullable String> eventsOf(long accountId) {
        return jdbc.queryForList(
                "SELECT details FROM auth_event WHERE event_type = 'OPERATOR_STATEMENT_CHANGED'"
                        + " AND acting_account_id = ? AND result = 'SUCCESS' ORDER BY id",
                String.class,
                accountId);
    }

    /** A JSON object that keeps its null keys, which the application's own mapper would leave out. */
    private static ObjectNode statement(
            @Nullable String name,
            @Nullable String statementUrl,
            @Nullable Boolean notEmployer,
            @Nullable String supportResources) {
        return JsonMapper.shared()
                .createObjectNode()
                .put("name", name)
                .put("statementUrl", statementUrl)
                .put("notEmployer", notEmployer)
                .put("supportResources", supportResources);
    }

    private String admin() {
        return "mock-jwt-admin-" + adminId;
    }

    private OperatorStatementSettingsDTO get() {
        return Objects.requireNonNull(webTestClient
                .get()
                .uri(URI)
                .headers(headers -> headers.setBearerAuth(admin()))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(OperatorStatementSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private OperatorStatementSettingsDTO save(String etag, ObjectNode body) {
        return Objects.requireNonNull(put(admin(), etag, body)
                .expectStatus()
                .isOk()
                .expectBody(OperatorStatementSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec put(@Nullable String token, @Nullable String etag, ObjectNode body) {
        // An anonymous write carries a CSRF token, so that authentication, not CSRF, is what refuses it.
        Consumer<HttpHeaders> caller;
        if (token == null) {
            caller = TestAuthUtils.withCsrf(TestAuthUtils.fetchCsrfToken(webTestClient));
        } else {
            String bearer = token;
            caller = headers -> headers.setBearerAuth(bearer);
        }
        return webTestClient
                .put()
                .uri(URI)
                .headers(headers -> {
                    caller.accept(headers);
                    if (etag != null) {
                        headers.set(HttpHeaders.IF_MATCH, etag);
                    }
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body.toString())
                .exchange();
    }
}
