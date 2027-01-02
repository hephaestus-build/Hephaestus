package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataStoreReceipt;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.EntityExchangeResult;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * What an admin sees of a request about a person: names, states and counts. Only the copy for a person who never signed in
 * holds records.
 */
class PersonDataDeliveryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TANSWERS";
    private static final String CHANNEL = "CANSWERS";

    @Autowired
    private WebTestClient client;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private ExportRunner exports;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    private Workspace workspace;
    private long person;
    private long admin;

    @BeforeEach
    void setUpPerson() {
        String suffix = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000L));
        workspace = createWorkspace(
                "answers-" + suffix, "Answers", "answers-" + suffix, AccountType.ORG, persistUser("ans-" + suffix));
        person = Objects.requireNonNull(persistAccount("Previewed person").getId());
        admin = Objects.requireNonNull(
                persistOrganizationAdmin("Previewing admin").getId());
        workspaceMembershipService.createMembership(workspace, person, Membership.WorkspaceRole.MEMBER);
    }

    @Test
    void shouldTellTheAdminHowManyRecordsEachStoreHoldsAlsoZero() {
        UUID without = previewPerson();
        slackMessage("1795680000.000001", "Text written in Slack");
        UUID with = previewPerson();

        assertThat(recordsForTheAdmin(without, "slack_message")).isZero();
        assertThat(recordsForTheAdmin(with, "slack_message")).isOne();
    }

    @Test
    void shouldTellTheAdminHowFarAnErasureIsWithEachStore() {
        UUID request = previewPerson();
        personData.requestErasure(request, admin, true, false);
        jdbc.update(
                "UPDATE person_data_request SET completed_json=? WHERE id=?",
                mapper.writeValueAsString(Map.of("slack_message", new PersonDataStoreReceipt(3, Instant.now(), admin))),
                request);
        assertThat(stateForTheAdmin(request, "slack_message")).isEqualTo("DONE");
        assertThat(stateForTheAdmin(request, "review_check")).isEqualTo("NOT_DONE");

        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);
        assertThat(stateForTheAdmin(request, "slack_message")).isEqualTo("DONE");
        assertThat(stateForTheAdmin(request, "review_check")).isEqualTo("NOT_CONFIRMED");
    }

    /** The account is gone when a later step of the erasure stops, and its row holds a stand-in for the name. */
    @Test
    void shouldShowNoNameWhenTheErasureStoppedAfterItDeletedTheAccount() {
        UUID request = previewPerson();
        assertThat(answerToTheAdmin(request).path("scope").path("accountName").asString())
                .isEqualTo("Previewed person");

        personData.requestErasure(request, admin, true, false);
        jdbc.update("UPDATE account SET status='DELETED',display_name='deleted-account' WHERE id=?", person);
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);

        JsonNode scope = answerToTheAdmin(request).path("scope");
        assertThat(scope.path("accountId").asLong()).isEqualTo(person);
        assertThat(scope.has("accountName")).isFalse();
    }

    @Test
    void shouldTellTheAdminWhetherTheIdentitiesFoundAnyData() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        var mistyped = List.<Map<String, Object>>of(Map.of("serverId", provider, "subject", unlinkedUserId()));
        preview(null, mistyped);

        assertThat(answerToTheAdmin(preview(null, mistyped)).path("dataFound").asBoolean(true))
                .as("an earlier preview of the same identity is no data of a person")
                .isFalse();
        assertThat(answerToTheAdmin(previewPerson()).path("dataFound").asBoolean(false))
                .isTrue();
    }

    /** The name and the login let the admin see whose ID it is. A completed request holds neither. */
    @Test
    void shouldShowTheNameAndTheLoginOfThePersonOnlyWhileThePersonIsKnown() {
        String login = "resolved-" + ThreadLocalRandom.current().nextLong(1_000_000L);
        var user = persistUser(login);
        long account = accountId(user);
        jdbc.update("UPDATE account SET display_name='Resolved Person' WHERE id=?", account);

        UUID request = preview(account, List.of());

        JsonNode scope = answerToTheAdmin(request).path("scope");
        assertThat(scope.path("accountName").asString()).isEqualTo("Resolved Person");
        assertThat(scope.path("identities")).singleElement().satisfies(identity -> {
            assertThat(identity.path("subject").asString()).isEqualTo(Long.toString(user.getNativeId()));
            assertThat(identity.path("login").asString()).isEqualTo(login);
            assertThat(identity.has("providerTeamId"))
                    .as("a GitHub account has no workspace")
                    .isFalse();
        });
        assertThat(auditDetails("PERSON_DATA_PREVIEWED", request)).containsExactly("{\"request\":\"" + request + "\"}");

        personData.requestErasure(request, admin, true, false);
        personData.run(request);

        JsonNode erased = answerToTheAdmin(request);
        assertThat(erased.path("state").asString()).isEqualTo("COMPLETE");
        assertThat(erased.path("stores"))
                .isNotEmpty()
                .allSatisfy(store -> assertThat(store.path("state").asString()).isEqualTo("DONE"));
        assertThat(erased.has("scope")).isFalse();
        assertThat(erased.toString()).doesNotContain("Resolved Person", login);
        assertThat(jdbc.queryForObject(
                        "SELECT row_to_json(r)::text FROM person_data_request r WHERE id=?", String.class, request))
                .contains(request.toString())
                .doesNotContain("Resolved Person", login);

        // The person's ID is still known here, but the row holds a stand-in for the login.
        var formerId = List.<Map<String, Object>>of(
                Map.of("serverId", user.getServerId(), "subject", Long.toString(user.getNativeId())));
        assertThat(answerToTheAdmin(preview(null, formerId)).path("scope").path("identities"))
                .singleElement()
                .satisfies(identity -> assertThat(identity.has("login")).isFalse());
    }

    @Test
    void shouldLogNeitherTheNameNorTheLoginOfThePerson() {
        String login = "unlogged-" + ThreadLocalRandom.current().nextLong(1_000_000L);
        long account = accountId(persistUser(login));
        jdbc.update("UPDATE account SET display_name='Unlogged Person' WHERE id=?", account);
        var logger = (Logger) LoggerFactory.getLogger("de.tum.cit.aet.hephaestus");
        Level level = logger.getLevel();
        var logged = new ListAppender<ILoggingEvent>();
        logged.start();
        logger.addAppender(logged);
        logger.setLevel(Level.TRACE);
        try {
            UUID request = preview(account, List.of());
            assertThat(answerToTheAdmin(request).toString()).contains("Unlogged Person", login);
            personData.requestErasure(request, admin, true, false);
            personData.run(request);
            answerToTheAdmin(request);
        } finally {
            logger.setLevel(level);
            logger.detachAppender(logged);
        }

        assertThat(List.copyOf(logged.list))
                .extracting(event -> event.getFormattedMessage() + event.getKeyValuePairs() + event.getMDCPropertyMap())
                .anyMatch(line -> line.contains("hard-deleted accountId=" + account))
                .noneMatch(line -> line.contains("Unlogged Person") || line.contains(login));
    }

    @Test
    void shouldGiveAnUnknownIdentityNoLoginWhenAnotherIdentityOfTheRequestHasOne() {
        var known = persistUser("known-" + ThreadLocalRandom.current().nextLong(1_000_000L));
        String unknown = unlinkedUserId();

        JsonNode scope = answerToTheAdmin(preview(
                        null,
                        List.of(
                                Map.of("serverId", known.getServerId(), "subject", Long.toString(known.getNativeId())),
                                Map.of("serverId", known.getServerId(), "subject", unknown))))
                .path("scope");

        assertThat(scope.has("accountName")).isFalse();
        assertThat(scope.path("identities")).hasSize(2).allSatisfy(identity -> {
            if (identity.path("subject").asString().equals(unknown))
                assertThat(identity.has("login")).isFalse();
            else assertThat(identity.path("login").asString()).isEqualTo(known.getLogin());
        });
    }

    /** When another person takes over a login, Hephaestus gives the former holder a stand-in until the next sync. */
    @Test
    void shouldShowNoLoginWhenTheRowHoldsAStandInForATakenLogin() {
        var user = persistUser("taken-" + ThreadLocalRandom.current().nextLong(1_000_000L));
        jdbc.update("UPDATE provider_user SET login='RENAMED_'||id WHERE id=?", user.getId());

        UUID request = preview(
                null, List.of(Map.of("serverId", user.getServerId(), "subject", Long.toString(user.getNativeId()))));

        assertThat(answerToTheAdmin(request).path("scope").path("identities"))
                .singleElement()
                .satisfies(identity -> assertThat(identity.has("login")).isFalse());
    }

    private List<@Nullable String> auditDetails(String type, UUID request) {
        return jdbc.queryForList(
                "SELECT details FROM auth_event WHERE event_type=? AND acting_account_id=? AND details LIKE ?"
                        + " ORDER BY occurred_at, id",
                String.class,
                type,
                admin,
                "{\"request\":\"" + request + "\"%");
    }

    /** Hephaestus gives a person whose work it collected an account that nobody signed in to. */
    @Test
    void shouldGiveTheAdminTheOwnExportOfAPersonWhoNeverSignedIn() {
        long account =
                accountId(persistUser("collected-" + ThreadLocalRandom.current().nextLong(1_000_000L)));
        workspaceMembershipService.createMembership(workspace, account, Membership.WorkspaceRole.MEMBER);
        slackMessage("1795680000.000003", "Written before the first sign-in", account);
        UUID request = preview(account, List.of());

        jdbc.update("UPDATE account SET status='UNCLAIMED' WHERE id=?", account);
        assertThat(noOwnExport(request)).isEqualTo("NEVER_SIGNED_IN");
        JsonNode copy = copy(request);

        assertThat(copy.toString()).contains("Written before the first sign-in");
        JsonNode own = mapper.readTree(mapper.writeValueAsString(transactions.execute(status -> {
            owners.ofJob(account);
            return exports.render(account);
        })));
        for (JsonNode file : List.of(copy, own))
            ((ObjectNode) file.required("stores")).remove("auth_event_copied_person");
        PersonDataParity.sameFile(own, copy);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ACTIVE", "DELETING"})
    void shouldRefuseTheCopyOfAPersonWhoSignedIn(String status) {
        UUID request = previewPerson();
        jdbc.update("UPDATE account SET status=? WHERE id=?", status, person);

        assertThat(noOwnExport(request)).isEmpty();
        assertThat(copyResponse(request, admin(admin)).getStatus().value()).isEqualTo(409);
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request)).isEmpty();
    }

    /** An admin could otherwise block a person, read their private conversations and unblock them. */
    @Test
    void shouldRefuseTheCopyOfABlockedAccountUntilThePersonCanExportAgain() {
        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", person);
        UUID request = previewPerson();

        assertThat(noOwnExport(request)).isEqualTo("BLOCKED");
        assertThat(copyResponse(request, admin(admin)).getStatus().value()).isEqualTo(409);
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request)).isEmpty();
    }

    private String noOwnExport(UUID request) {
        return answerToTheAdmin(request).path("scope").path("noOwnExport").asString("");
    }

    @Test
    void shouldNameThePersonInTheAuditTrailUntilTheErasure() {
        var user = persistUser("unlinked-" + ThreadLocalRandom.current().nextLong(1_000_000L));
        String subject = Long.toString(user.getNativeId());
        UUID request = preview(null, List.of(Map.of("serverId", user.getServerId(), "subject", subject)));

        JsonNode copy = copy(request);

        assertThat(copy.has("account")).isFalse();
        assertThat(copy.path("leftOut").asString()).isNotBlank();
        assertThat(copy.path("stores").path("provider_user").toString()).contains(user.getLogin());
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request))
                .singleElement()
                .satisfies(details -> {
                    JsonNode named = mapper.readTree(Objects.requireNonNull(details));
                    assertThat(named.propertyNames()).containsExactly("request", "identities");
                    assertThat(named.path("identities")).singleElement().satisfies(identity -> {
                        assertThat(identity.path("serverId").asLong()).isEqualTo(user.getServerId());
                        assertThat(identity.path("subject").asString()).isEqualTo(subject);
                    });
                });

        personData.requestErasure(request, admin, true, false);
        personData.run(request);

        assertThat(answerToTheAdmin(request).path("state").asString()).isEqualTo("COMPLETE");
        assertThat(jdbc.queryForList(
                        "SELECT details FROM auth_event WHERE event_type='PERSON_DATA_EXPORTED' AND acting_account_id=?",
                        String.class,
                        admin))
                .as("the event stays, without the identity")
                .containsExactly((String) null);
        assertThat(copyResponse(request, admin(admin)).getStatus().value()).isEqualTo(409);
    }

    @Test
    void shouldRefuseTheCopyWhenTheCallerIsNotAnOrganizationAdmin() {
        jdbc.update("UPDATE account SET status='UNCLAIMED' WHERE id=?", person);
        UUID request = previewPerson();
        long workspaceAdmin =
                Objects.requireNonNull(persistAccount("Workspace admin").getId());
        workspaceMembershipService.createMembership(workspace, workspaceAdmin, Membership.WorkspaceRole.ADMIN);
        String instanceAdmin =
                "mock-jwt-admin-" + persistInstanceAdmin("Instance admin").getId();
        for (String caller : new String[] {member(workspaceAdmin), instanceAdmin})
            assertThat(copyResponse(request, caller).getStatus().value()).isEqualTo(403);
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request)).isEmpty();
    }

    @Test
    void shouldRefuseThePreviewWhenTheCallerIsNotAnOrganizationAdmin() {
        String instanceAdmin =
                "mock-jwt-admin-" + persistInstanceAdmin("Instance admin").getId();
        for (String caller : new String[] {member(person), instanceAdmin}) {
            client.post()
                    .uri("/admin/person-data/preview")
                    .headers(h -> h.setBearerAuth(caller))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(Map.of("accountId", person, "identities", List.of()))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
    }

    private JsonNode copy(UUID request) {
        var response = copyResponse(request, admin(admin));
        assertThat(response.getStatus().value()).isEqualTo(200);
        assertThat(response.getResponseHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getResponseHeaders().getContentDisposition().isAttachment())
                .isTrue();
        return mapper.readTree(Objects.requireNonNull(response.getResponseBody()));
    }

    private EntityExchangeResult<byte[]> copyResponse(UUID request, String caller) {
        return client.post()
                .uri("/admin/person-data/{id}/copy", request)
                .headers(h -> h.setBearerAuth(caller))
                .exchange()
                .expectBody(byte[].class)
                .returnResult();
    }

    private UUID previewPerson() {
        return preview(person, List.of());
    }

    private UUID preview(@Nullable Long accountId, List<Map<String, Object>> identities) {
        Map<String, Object> body = accountId == null
                ? Map.of("identities", identities)
                : Map.of("accountId", accountId, "identities", identities);
        JsonNode preview = client.post()
                .uri("/admin/person-data/preview")
                .headers(h -> h.setBearerAuth(admin(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody();
        return UUID.fromString(Objects.requireNonNull(preview).path("id").asString());
    }

    private JsonNode storeForTheAdmin(UUID request, String name) {
        return answerToTheAdmin(request)
                .path("stores")
                .valueStream()
                .filter(store -> store.path("name").asString().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private String stateForTheAdmin(UUID request, String name) {
        return storeForTheAdmin(request, name).path("state").asString();
    }

    private long recordsForTheAdmin(UUID request, String name) {
        return storeForTheAdmin(request, name).path("records").asLong(-1);
    }

    private JsonNode answerToTheAdmin(UUID request) {
        return Objects.requireNonNull(client.get()
                .uri("/admin/person-data/{id}", request)
                .headers(h -> h.setBearerAuth(admin(admin)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private void slackMessage(String ts, String text) {
        slackMessage(ts, text, person);
    }

    private void slackMessage(String ts, String text, long author) {
        jdbc.update("""
                INSERT INTO slack.message (workspace_id, slack_team_id, slack_channel_id, slack_ts,
                                           author_account_id, text, ingested_at)
                VALUES (?, ?, ?, ?, ?, ?, now())
                """, workspace.getId(), TEAM, CHANNEL, ts, author, text);
    }

    /** A GitHub user id that no account links. */
    private static String unlinkedUserId() {
        return Long.toString(900_000_000L + ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static String admin(long account) {
        return "mock-jwt-organization-admin-" + account;
    }

    private static String member(long account) {
        return "mock-jwt-member-" + account;
    }
}
