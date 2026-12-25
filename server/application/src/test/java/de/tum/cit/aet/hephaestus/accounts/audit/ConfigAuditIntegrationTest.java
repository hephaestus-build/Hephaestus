package de.tum.cit.aet.hephaestus.accounts.audit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertAll;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditAction;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditActorKind;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.agentruns.catalog.LlmApiProtocol;
import de.tum.cit.aet.hephaestus.aimodels.catalog.CreateWorkspaceLlmConnectionRequestDTO;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmAuthMode;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolationException;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyViolations;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.ReviewOn;
import de.tum.cit.aet.hephaestus.practices.dto.CreatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeDTO;
import de.tum.cit.aet.hephaestus.practices.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end coverage of the config audit trail: that producers actually write rows, that the rows
 * say the right thing, and that a workspace admin can never read another workspace's history.
 */
class ConfigAuditIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ConfigAuditEventRepository configAuditEventRepository;

    @Autowired
    private AuthEventRepository authEventRepository;

    @Autowired
    private EntityManager entityManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @WithAdminUser
    void shouldRecordEachChangeOfASettingOnceAndAlsoItsReset() {
        Workspace workspace = setupWorkspace("audit-a");

        patchPracticeReview(workspace, Map.of("cooldownMinutes", 45));

        List<ConfigAuditEvent> rows = trailOf(workspace);
        assertThat(rows).hasSize(1);
        ConfigAuditEvent row = rows.getFirst();
        assertThat(row.getEntityType()).isEqualTo(ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS);
        assertThat(row.getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(row.changedKeyList()).containsExactly("cooldownMinutes");
        assertThat(row.getNewValue()).contains("45");
        // Untouched fields must survive into the snapshot, or the "from what to what" is a lie.
        // Present AND null, not absent: null is "inherit the fleet default", so a serializer that
        // dropped null keys would make clearing an override indistinguishable from never setting
        // one.
        assertThat(row.getNewValue()).contains("\"cooldownMinutes\":45");
        // Through the real filter chain (JWT -> CurrentAccount -> actor): USER, not SYSTEM, because
        // a
        // signed-in admin did this. The id stays null because the test harness mints a non-numeric
        // subject; production subjects are always the account id.
        assertThat(row.getActorKind()).isEqualTo(ConfigAuditActorKind.USER);
        assertThat(row.isElevatedViaInstanceAdmin()).isFalse();

        // A page that sends its whole form again must not hide the real changes.
        patchPracticeReview(workspace, Map.of("cooldownMinutes", 45));
        assertThat(trailOf(workspace)).as("after the same change again").hasSize(1);

        patchPracticeReview(workspace, Map.of("reset", List.of("COOLDOWN_MINUTES")));
        List<ConfigAuditEvent> afterReset = trailOf(workspace);
        assertThat(afterReset).as("after the reset").hasSize(2);
        assertThat(afterReset.get(1).changedKeyList()).containsExactly("cooldownMinutes");
        assertThat(afterReset.get(1).getNewValue()).contains("\"cooldownMinutes\":null");
    }

    @Test
    void shouldTagBothLedgersWhenAnInstanceAdminReachesAWorkspaceTheyAreNotAMemberOf() {
        Workspace workspace = setupWorkspace("audit-elevated");
        Account admin = persistInstanceAdmin("Elevation operator");
        long adminId = persistedId(admin);

        patchPracticeReviewAs(workspace, token(adminId), Map.of("cooldownMinutes", 47));

        ConfigAuditEvent row = reviewSettingsRowFor(workspace);
        assertThat(row.getActorAccountId()).isEqualTo(adminId);
        assertThat(row.isElevatedViaInstanceAdmin()).isTrue();
        // One marker for the access window, not one per request, although the patch is two
        // requests.
        assertThat(elevationEventsFor(adminId)).singleElement().satisfies(event -> {
            assertThat(event.getWorkspaceId()).isEqualTo(workspace.getId());
            assertThat(event.isElevatedViaInstanceAdmin()).isTrue();
        });
    }

    @Test
    void shouldTagNeitherLedgerWhenTheSameChangeIsMadeByAWorkspaceMember() {
        Workspace workspace = setupWorkspace("audit-member");
        User member = persistUser("audit-member-admin");
        ensureMembership(workspace, member, Membership.WorkspaceRole.ADMIN);
        Account account = accountRepository.findById(accountId(member)).orElseThrow();
        if (account.getStatus() == Account.Status.UNCLAIMED) account.claim();
        account.setAppRole(Account.AppRole.APP_ADMIN);
        accountRepository.saveAndFlush(account);
        long accountId = persistedId(account);

        patchPracticeReviewAs(workspace, token(accountId), Map.of("cooldownMinutes", 48));

        ConfigAuditEvent row = reviewSettingsRowFor(workspace);
        assertThat(row.getActorAccountId()).isEqualTo(accountId);
        assertThat(row.isElevatedViaInstanceAdmin()).isFalse();
        assertThat(elevationEventsFor(accountId))
                .as("no elevation marker for the account this test signed in as")
                .isEmpty();
    }

    @Test
    @WithAdminUser
    void togglingAFeatureFlagIsRecorded() {
        Workspace workspace = setupWorkspace("audit-features");

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/features", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("practicesEnabled", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        ConfigAuditEvent row = trailOf(workspace).stream()
                .filter(e -> e.getEntityType() == ConfigAuditEntityType.WORKSPACE_FEATURES)
                .findFirst()
                .orElseThrow();
        assertThat(row.getWorkspaceId()).isEqualTo(workspace.getId());
        assertThat(row.changedKeyList()).contains("practicesEnabled");
        assertThat(row.getNewValue()).contains("\"practicesEnabled\":true");
    }

    @Test
    @WithAdminUser
    void practiceDefinitionLifecycleIsRecordedWithoutPersistingCriteria() {
        Workspace workspace = setupWorkspace("audit-practice");

        PracticeDTO practice = webTestClient
                .post()
                .uri("/workspaces/{slug}/practices", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreatePracticeRequestDTO(
                        "focused-reviews",
                        "scm.pull_request",
                        DefinitionTestFixtures.authoring(definition(
                                "Focused reviews", "Initial private criteria describe retained review expectations.")),
                        null,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(PracticeDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(practice).isNotNull();

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/practices/{practiceSlug}", workspace.getWorkspaceSlug(), practice.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new UpdatePracticeRequestDTO(
                        DefinitionTestFixtures.authoring(definition(
                                "Focused code reviews",
                                "Updated private criteria describe retained review expectations.")),
                        practice.currentVersion().id(),
                        null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/practices/{practiceSlug}", workspace.getWorkspaceSlug(), practice.slug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        List<ConfigAuditEvent> rows = trailOf(workspace).stream()
                .filter(row -> row.getEntityType() == ConfigAuditEntityType.PRACTICE_DEFINITION)
                .filter(row -> row.getEntityId().equals(String.valueOf(practice.id())))
                .toList();

        assertThat(rows)
                .extracting(ConfigAuditEvent::getAction)
                .containsExactly(ConfigAuditAction.CREATED, ConfigAuditAction.UPDATED, ConfigAuditAction.DELETED);
        assertThat(rows.get(0).getNewValue())
                .contains("\"versionId\":", "\"reviewDigest\":")
                .doesNotContain("Initial private criteria");
        assertThat(rows.get(1).changedKeyList()).containsExactlyInAnyOrder("versionId", "reviewDigest");
        assertThat(rows.get(1).getNewValue())
                .doesNotContain("Updated private criteria")
                .isNotEqualTo(rows.get(0).getNewValue());
        assertThat(rows.get(2).getNewValue()).isNull();
        assertThat(rows.get(2).getOldValue()).isEqualTo(rows.get(1).getNewValue());
    }

    @Test
    @WithMentorUser
    void aWorkspaceAdminIsRefusedAnotherWorkspacesTrail() {
        persistUser("mentor");
        // Deliberately not @WithAdminUser: app_admin carries cross-workspace elevation, so that
        // user
        // reads any workspace by design. The sibling test also administers both workspaces, so it
        // survives removing the gate. Only a caller who administers neither proves the gate binds.
        Workspace theirs = createWorkspace(
                "audit-gate-theirs",
                "Other Workspace",
                "audit-gate-theirs-org",
                AccountType.ORG,
                persistUser("audit-gate-theirs-owner"));

        // 404, not 403: a person who is not a member gets the answer of a workspace that does not exist,
        // before the admin gate is consulted.
        webTestClient
                .get()
                .uri("/workspaces/{slug}/config-audit", theirs.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithMentorUser
    void aNonInstanceAdminIsRefusedTheCrossWorkspaceView() {
        webTestClient
                .get()
                .uri("/admin/config-audit")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    /** One trail with three changes answers each filter, because each case is only another question about it. */
    @Test
    @WithAdminUser
    @ResourceLock(value = LlmCatalogTestFixtures.INSTANCE_SETTINGS, mode = ResourceAccessMode.READ)
    void shouldReturnOnlyTheChangesThatTheFilterNames() {
        Workspace workspace = setupWorkspace("audit-filters");
        patchPracticeReview(workspace, Map.of("cooldownMinutes", 45));
        createConnection(workspace, "primary");
        patchPracticeReview(workspace, Map.of("deliverToMerged", true));
        List<Long> trail = trailOf(workspace).stream()
                .map(ConfigAuditEvent::getId)
                .map(Objects::requireNonNull)
                .toList();
        assertThat(trail).hasSize(3);
        Long cooldown = trail.get(0);
        Long connection = trail.get(1);
        Long merged = trail.get(2);
        String own = String.valueOf(workspace.getId());
        String future = Instant.now().plusSeconds(60).toString();
        String past = Instant.now().minusSeconds(60).toString();

        assertAll(
                () -> assertFilterReturns(workspace, "entityType=WORKSPACE_LLM_CONNECTION", connection),
                () -> assertFilterReturns(workspace, "entityType=PRACTICE_REVIEW_SETTINGS", cooldown, merged),
                () -> assertFilterReturns(
                        workspace,
                        "entityType=WORKSPACE_LLM_CONNECTION&entityType=PRACTICE_REVIEW_SETTINGS",
                        cooldown,
                        connection,
                        merged),
                () -> assertFilterReturns(workspace, "action=CREATED", connection),
                () -> assertFilterReturns(workspace, "action=DELETED"),
                () -> assertFilterReturns(workspace, "action=CREATED&action=DELETED", connection),
                () -> assertFilterReturns(workspace, "changedKey=deliverToMerged", merged),
                () -> assertFilterReturns(workspace, "actorId=999999"),
                () -> assertFilterReturns(workspace, "from=" + future),
                () -> assertFilterReturns(workspace, "from=" + past, cooldown, connection, merged),
                () -> assertFilterReturns(workspace, "to=" + past),
                () -> assertFilterReturns(workspace, "to=" + future, cooldown, connection, merged),
                () -> assertFilterReturns(
                        workspace, "entityType=PRACTICE_REVIEW_SETTINGS&entityId=" + own, cooldown, merged),
                () -> assertFilterReturns(workspace, "entityType=PRACTICE_REVIEW_SETTINGS&entityId=999999"),
                // Id spaces are per type, so an unqualified ID would match across types by accident.
                () -> readTrail(workspace, "entityId=" + own)
                        .expectStatus()
                        .isBadRequest()
                        .expectBody(Void.class));

        // A filter on a present type also finds the rows that are stored under its earlier name.
        jdbcTemplate.update("UPDATE config_audit_event SET entity_type = 'AGENT_BINDING' WHERE id = ?", cooldown);

        assertAll(
                () -> assertFilterReturns(workspace, "entityType=MODEL_ASSIGNMENT", cooldown),
                () -> assertFilterReturns(workspace, "entityType=AGENT_BINDING", cooldown),
                () -> assertFilterReturns(workspace, "entityType=AGENT_CONFIG"),
                () -> assertFilterReturns(workspace, "entityType=PRACTICE_REVIEW_SETTINGS", merged));
    }

    /**
     * The newest change comes first. Two changes share an instant, which a normal write rarely does, and the page ends
     * between them, so the cursor must hold the ID too.
     */
    @Test
    @WithAdminUser
    void shouldWalkTheTrailOnceAndShowAndCountOnlyTheScopeOfEachConsole() {
        Workspace mine = setupWorkspace("audit-pages-mine");
        Workspace theirs = setupWorkspace("audit-pages-theirs");
        // The trail of the instance holds the changes of other tests too, so its questions name who made the change.
        long operator = persistedId(persistInstanceAdmin("Audit operator"));
        patchPracticeReviewAs(mine, token(operator), Map.of("cooldownMinutes", 45));
        patchPracticeReviewAs(mine, token(operator), Map.of("cooldownMinutes", 50));
        patchPracticeReviewAs(mine, token(operator), Map.of("cooldownMinutes", 55));
        patchPracticeReviewAs(theirs, token(operator), Map.of("cooldownMinutes", 15));
        List<Long> trail = trailOf(mine).stream()
                .map(ConfigAuditEvent::getId)
                .map(Objects::requireNonNull)
                .toList();
        assertThat(trail).hasSize(3);
        jdbcTemplate.update(
                "UPDATE config_audit_event SET occurred_at = ? WHERE workspace_id = ?",
                Timestamp.from(Instant.parse("2026-07-01T00:00:00Z")),
                mine.getId());
        jdbcTemplate.update(
                "UPDATE config_audit_event SET occurred_at = ? WHERE id = ?",
                Timestamp.from(Instant.parse("2026-07-02T00:00:00Z")),
                trail.get(0));

        String path = "/workspaces/" + mine.getWorkspaceSlug() + "/config-audit";
        var first = auditPage(path + "?size=2");
        assertThat(ids(first)).containsExactly(trail.get(0), trail.get(2));
        var second =
                auditPage(path + "?size=2&cursor=" + first.get("nextCursor").asString());
        assertThat(ids(second)).containsExactly(trail.get(1));
        assertThat(second.has("nextCursor")).isFalse();
        assertThat(workspaces(first)).as("the workspace's own trail").containsOnly(mine.getId());

        assertThat(workspaces(auditPage("/admin/config-audit?actorId=" + operator)))
                .as("the trail of the instance")
                .containsExactlyInAnyOrder(mine.getId(), mine.getId(), mine.getId(), theirs.getId());
        assertThat(workspaces(auditPage("/admin/config-audit?actorId=" + operator + "&workspaceId=" + theirs.getId())))
                .as("the trail of the instance, narrowed to one workspace")
                .containsExactly(theirs.getId());

        assertCount(path + "/count", 3);
        assertCount("/admin/config-audit/count?actorId=" + operator, 4);
        assertCount("/admin/config-audit/count?actorId=" + operator + "&workspaceId=" + theirs.getId(), 1);
    }

    @Test
    @WithAdminUser
    @Transactional
    @ResourceLock(TenancyViolations.COUNT)
    void anUnscopedReadOfTheAuditTableIsCaughtByTenancyEnforcement() {
        // Pins that the table is registered workspace-scoped; isolation itself is carried by the
        // gate
        // and by findForWorkspace.
        assertThatThrownBy(() -> entityManager
                        .createNativeQuery("SELECT * FROM config_audit_event", ConfigAuditEvent.class)
                        .getResultList())
                .isInstanceOf(TenancyViolationException.class)
                .hasMessageContaining("config_audit_event");
    }

    private static List<Long> ids(JsonNode page) {
        return page.get("content")
                .valueStream()
                .map(entry -> entry.get("id").asLong())
                .toList();
    }

    private static List<Long> workspaces(JsonNode page) {
        return page.get("content")
                .valueStream()
                .map(entry -> entry.get("workspaceId").asLong())
                .toList();
    }

    private JsonNode auditPage(String uri) {
        String body = webTestClient
                .get()
                .uri(uri)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        return new JsonMapper().readTree(body);
    }

    private void assertCount(String path, int expected) {
        webTestClient
                .get()
                .uri(path)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .isEqualTo(expected);
    }

    private void assertFilterReturns(Workspace workspace, String filter, Long... ids) {
        readTrail(workspace, filter)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[*].id")
                .<List<Number>>value(found -> assertThat(
                                found.stream().map(Number::longValue).toList())
                        .as(filter)
                        .containsExactlyInAnyOrder(ids));
    }

    private WebTestClient.ResponseSpec readTrail(Workspace workspace, String filter) {
        return webTestClient
                .get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/config-audit?" + filter)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }

    /** The workspace's changes, the oldest first. */
    private List<ConfigAuditEvent> trailOf(Workspace workspace) {
        return configAuditEventRepository
                .findAllById(jdbcTemplate.query(
                        "SELECT id FROM config_audit_event WHERE workspace_id = ?",
                        (row, _) -> row.getLong("id"),
                        workspace.getId()))
                .stream()
                .sorted(Comparator.comparing(ConfigAuditEvent::getId))
                .toList();
    }

    private Workspace setupWorkspace(String slug) {
        User owner = persistUser(slug + "-owner");
        Workspace workspace = createWorkspace(slug, "Audit Workspace", slug + "-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        return workspace;
    }

    private void patchPracticeReview(Workspace workspace, Map<String, Object> body) {
        patchPracticeReviewAs(workspace, TestAuthUtils.getCurrentUserToken(), body);
    }

    private void patchPracticeReviewAs(Workspace workspace, String token, Map<String, Object> body) {
        String slug = workspace.getWorkspaceSlug();
        String version = webTestClient
                .get()
                .uri("/workspaces/{slug}/practices/review-settings", slug)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .returnResult(Void.class)
                .getResponseHeaders()
                .getETag();
        String etag = Objects.requireNonNull(version, "the settings endpoint always answers with an ETag");

        webTestClient
                .patch()
                .uri("/workspaces/{slug}/practices/review-settings", slug)
                .headers(headers -> {
                    headers.setBearerAuth(token);
                    headers.setIfMatch(etag);
                })
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    /** Authenticates as one specific account id — the JWT subject the native-auth filters read. */
    private static String token(long accountId) {
        return "mock-jwt-sub-" + accountId;
    }

    private ConfigAuditEvent reviewSettingsRowFor(Workspace workspace) {
        return trailOf(workspace).stream()
                .filter(e -> e.getEntityType() == ConfigAuditEntityType.PRACTICE_REVIEW_SETTINGS)
                .reduce((first, second) -> {
                    throw new AssertionError("the patch wrote more than one review-settings row");
                })
                .orElseThrow(() -> new AssertionError("the patch wrote no review-settings row"));
    }

    private List<AuthEvent> elevationEventsFor(long accountId) {
        return authEventRepository.findByAccountSince(accountId, Instant.EPOCH).stream()
                .filter(event -> event.getEventType() == AuthEvent.EventType.WORKSPACE_ELEVATION)
                .toList();
    }

    private static long persistedId(Account account) {
        return Objects.requireNonNull(account.getId(), "the account must be persisted");
    }

    private void createConnection(Workspace workspace, String slug) {
        webTestClient
                .post()
                .uri("/workspaces/{slug}/llm/connections", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new CreateWorkspaceLlmConnectionRequestDTO(
                        slug,
                        "My Provider",
                        LlmCatalogTestFixtures.PUBLIC_BASE_URL,
                        LlmApiProtocol.OPENAI_COMPLETIONS,
                        LlmAuthMode.BEARER,
                        "sk-workspace-secret-9999",
                        true,
                        null))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody(Void.class);
    }

    private static PracticeDefinition definition(String name, String criteria) {
        return DefinitionTestFixtures.withLineNotes(
                DefinitionTestFixtures.withReviewOn(
                        DefinitionTestFixtures.definition(name, criteria), new ReviewOn(List.of(), Map.of())),
                false);
    }
}
