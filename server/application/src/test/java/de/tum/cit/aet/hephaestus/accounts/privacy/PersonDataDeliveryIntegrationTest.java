package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataDeliveryController.PersonDataDeliveryDTO;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ADR 0164 decision 2 (#5390): an instance admin answers an access request by delivering the preview's records to the
 * person's own data exports. Only the person downloads them. A download shows only the rows that the preview froze and
 * that the person's current scope still selects, as they are at the download.
 */
class PersonDataDeliveryIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEAM = "TDELIVERY";
    private static final String CHANNEL = "CDELIVERY";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private PersonDataRegistry registry;

    @Autowired
    private SlackMessageRepository slackMessages;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PersonDataDelivery delivery;

    @Autowired
    private ObjectMapper mapper;

    private Workspace workspace;
    private long person;
    private long admin;

    @BeforeEach
    void setUpPerson() {
        String suffix = Long.toString(ThreadLocalRandom.current().nextLong(1_000_000L));
        workspace = createWorkspace(
                "delivery-" + suffix, "Delivery", "delivery-" + suffix, AccountType.ORG, persistUser("dlv-" + suffix));
        person = Objects.requireNonNull(persistAccount("Delivered person").getId());
        admin = Objects.requireNonNull(persistInstanceAdmin("Delivering admin").getId());
        workspaceMembershipService.createMembership(workspace, person, Membership.WorkspaceRole.MEMBER);
    }

    @Test
    void shouldServeTheRecordsOnlyToThePersonWhenAnAdminDeliversThem() {
        slackMessage("1795680000.000001", "Text written in Slack");
        UUID request = previewPerson();

        deliver(request).isOk().expectBody().jsonPath("$.deliveredAt").exists();
        assertThat(storesForTheAdmin(request))
                .allSatisfy(store -> assertThat(store.propertyNames()).containsExactlyInAnyOrder("name", "state"));

        assertThat(deliveries(person)).extracting(PersonDataDeliveryDTO::id).containsExactly(request);
        var file = download(person, request);
        assertThat(file.propertyNames())
                .containsExactly("schemaVersion", "generatedAt", "deliveredAt", "scope", "stores");
        assertThat(file.path("schemaVersion").asString()).isEqualTo("1.0");
        assertThat(file.path("scope").propertyNames())
                .containsExactly(
                        "accountId",
                        "identities",
                        "userIds",
                        "conversationIds",
                        "outlineDocumentIds",
                        "scmArtifactIds",
                        "derivedJobIds",
                        "names",
                        "derivedResultIds");
        var stores = file.path("stores");
        assertThat(stores.propertyNames())
                .containsExactlyElementsOf(registry.stores().stream()
                        .map(PersonDataContributor::store)
                        .toList());
        assertThat(stores.path("account").path(0).propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "display_name",
                        "primary_email",
                        "status",
                        "public_activity_visible",
                        "ai_choice",
                        "ai_choice_at",
                        "ai_choice_wording",
                        "ai_personal_scope_at",
                        "first_agreement_answered_at",
                        "restore_notice_dismissed_at",
                        "feedback_delivery_enabled",
                        "created_at",
                        "time_zone",
                        "passkey_protection_enabled");
        assertThat(stores.path("slack_message").path(0).propertyNames())
                .containsExactlyInAnyOrder(
                        "id",
                        "workspace_id",
                        "slack_team_id",
                        "slack_channel_id",
                        "slack_ts",
                        "slack_thread_ts",
                        "author_slack_user_id",
                        "text",
                        "edited_at",
                        "deleted_at",
                        "ingested_at",
                        "author_account_id");
        assertThat(stores.path("slack_message"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEqualTo("Text written in Slack"));
        downloadStatus(admin, request).isNotFound().expectBody(Void.class);
        long other = Objects.requireNonNull(persistAccount("Another person").getId());
        downloadStatus(other, request).isNotFound().expectBody(Void.class);
        assertThat(deliveries(admin)).extracting(PersonDataDeliveryDTO::id).doesNotContain(request);
        assertThat(deliveries(other)).isEmpty();
    }

    /** How much a store holds, or that it holds nothing, would show the admin how the person uses Hephaestus. */
    @Test
    void shouldAnswerTheAdminTheSameWhetherOrNotAStoreHoldsRows() {
        UUID without = previewPerson();
        slackMessage("1795680000.000001", "Text written in Slack");
        UUID with = previewPerson();

        assertThat(personData.get(without).request().getCountsJson()).contains("\"slack_message\":0");
        assertThat(personData.get(with).request().getCountsJson()).contains("\"slack_message\":1");
        assertThat(storesForTheAdmin(with))
                .isNotEmpty()
                .isEqualTo(storesForTheAdmin(without))
                .allSatisfy(store -> {
                    assertThat(store.propertyNames()).containsExactlyInAnyOrder("name", "state");
                    assertThat(store.path("state").asString()).isEqualTo("NOT_DONE");
                });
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
        assertThat(stateForTheAdmin(request, "feedback")).isEqualTo("NOT_DONE");

        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);
        assertThat(stateForTheAdmin(request, "slack_message")).isEqualTo("DONE");
        assertThat(stateForTheAdmin(request, "feedback")).isEqualTo("NOT_CONFIRMED");
    }

    /** The account is gone when a later step of the erasure stops, and its row holds a stand-in for the name. */
    @Test
    void shouldShowNoNameWhenTheErasureStoppedAfterItDeletedTheAccount() {
        UUID request = previewPerson();
        assertThat(answerToTheAdmin(request).path("scope").path("accountName").asString())
                .isEqualTo("Delivered person");

        personData.requestErasure(request, admin, true, false);
        jdbc.update("UPDATE account SET status='DELETED',display_name='deleted-account' WHERE id=?", person);
        jdbc.update(
                "UPDATE person_data_request SET state='FAILED',failure_code='STORE_ERASURE_FAILED' WHERE id=?",
                request);

        JsonNode scope = answerToTheAdmin(request).path("scope");
        assertThat(scope.path("accountId").asLong()).isEqualTo(person);
        assertThat(scope.has("accountName")).isFalse();
    }

    /** The admin sees no numbers, so the answer must tell an identity with a typing error from the right one. */
    @Test
    void shouldTellTheAdminWhetherTheIdentitiesFoundAnyData() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        var mistyped = List.<Map<String, Object>>of(Map.of("providerId", provider, "subject", unlinkedUserId()));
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
                Map.of("providerId", user.getProviderId(), "subject", Long.toString(user.getNativeId())));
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
                                Map.of(
                                        "providerId",
                                        known.getProviderId(),
                                        "subject",
                                        Long.toString(known.getNativeId())),
                                Map.of("providerId", known.getProviderId(), "subject", unknown))))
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
        jdbc.update("UPDATE \"user\" SET login='RENAMED_'||id WHERE id=?", user.getId());

        UUID request = preview(
                null,
                List.of(Map.of("providerId", user.getProviderId(), "subject", Long.toString(user.getNativeId()))));

        assertThat(answerToTheAdmin(request).path("scope").path("identities"))
                .singleElement()
                .satisfies(identity -> assertThat(identity.has("login")).isFalse());
    }

    @Autowired
    private OwnerScope owners;

    @Test
    void shouldExportOnlyThePersonsSavedCheckIns() {
        UUID id = UUID.randomUUID();
        for (long account : List.of(person, admin)) {
            transactions.executeWithoutResult(status -> {
                owners.ofJob(account);
                jdbc.update("""
                        INSERT INTO mentor_check_in(id, account_id, request_id, weekday, local_time, time_zone, state,
                            revision, created_at, updated_at)
                        VALUES (?, ?, ?, 'MONDAY', '09:00', 'Europe/Berlin', 'PAUSED', 2, now(), now())
                        """, account == person ? id : UUID.randomUUID(), account, UUID.randomUUID());
            });
        }
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);
        assertThat(download(person, request).path("stores").path("mentor_check_in"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asString()).isEqualTo(id.toString());
                    assertThat(row.path("state").asString()).isEqualTo("PAUSED");
                    assertThat(row.path("time_zone").asString()).isEqualTo("Europe/Berlin");
                });
    }

    /** The account row carries when the person last answered the first agreement choices. */
    @Test
    void shouldCarryTheFirstAgreementAnswerInTheAccountRow() {
        jdbc.update(
                "UPDATE account SET first_agreement_answered_at = TIMESTAMPTZ '2026-12-03 10:00:00+00' WHERE id=?",
                person);
        UUID request = previewPerson();

        deliver(request).isOk().expectBody(Void.class);

        assertThat(download(person, request).path("stores").path("account"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asString()).isEqualTo(Long.toString(person));
                    assertThat(row.path("first_agreement_answered_at").asString())
                            .startsWith("2026-12-03");
                });
    }

    @Test
    void shouldKeepTheFirstDeliveryWhenAnAdminDeliversTwice() {
        UUID request = previewPerson();
        Instant expiry =
                Objects.requireNonNull(personData.get(request).request().getExpiresAt());

        deliver(request).isOk().expectBody(Void.class);
        Instant delivered =
                Objects.requireNonNull(personData.get(request).request().getDeliveredAt());
        deliver(request).isOk().expectBody(Void.class);

        assertThat(deliveries(person)).singleElement().satisfies(d -> {
            assertThat(d.expiresAt()).isEqualTo(expiry);
            assertThat(d.deliveredAt()).isEqualTo(delivered);
        });
        // The audit trail names the request, never the person. Each call records one event, and the repeat says so.
        assertThat(auditDetails("PERSON_DATA_PREVIEWED", request)).containsExactly("{\"request\":\"" + request + "\"}");
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request))
                .containsExactly(
                        "{\"request\":\"" + request + "\",\"first\":true}",
                        "{\"request\":\"" + request + "\",\"first\":false}");
    }

    private long exportEvents() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM auth_event WHERE event_type='PERSON_DATA_EXPORTED' AND acting_account_id=?",
                Long.class,
                admin));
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

    @Test
    void shouldLeaveOutARowWhenItWasCreatedAfterThePreview() {
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);
        slackMessage("1795680000.000002", "Written after the preview");
        share(person, admin);

        JsonNode stores = download(person, request).path("stores");

        assertThat(stores.path("slack_message")).isEmpty();
        assertThat(stores.path("support_share")).isEmpty();
    }

    /**
     * A share whose transaction starts before the preview, with an earlier creation time, and commits after it is not
     * in the preview's frozen keys (review finding 1 on #5299).
     */
    @Test
    void shouldLeaveOutAShareWhenItCommitsAfterThePreview() throws Exception {
        var inserted = new CountDownLatch(1);
        var previewed = new CountDownLatch(1);
        CompletableFuture<UUID> late = CompletableFuture.supplyAsync(() -> transactions.execute(status -> {
            UUID id = share(person, admin);
            inserted.countDown();
            await(previewed);
            return id;
        }));
        assertThat(inserted.await(30, TimeUnit.SECONDS)).isTrue();
        UUID request = previewPerson();
        previewed.countDown();
        UUID share = late.get(30, TimeUnit.SECONDS);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM support_share WHERE id=?", Long.class, share))
                .isOne();

        deliver(request).isOk().expectBody(Void.class);

        assertThat(download(person, request).path("stores").path("support_share"))
                .extracting(row -> row.path("id").asString())
                .doesNotContain(share.toString());
    }

    @Test
    void shouldShowTheCurrentContentWhenAFrozenRowChangedAfterThePreview() {
        String text = "Text the person deletes later";
        slackMessage("1795680000.000003", text);
        UUID shared = share(person, admin);
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);

        slackMessages.tombstone(workspace.getId(), TEAM, CHANNEL, "1795680000.000003", Instant.now());
        jdbc.update("DELETE FROM support_share WHERE id=?", shared);

        JsonNode stores = download(person, request).path("stores");
        assertThat(stores.toString()).doesNotContain(text);
        assertThat(stores.path("support_share")).isEmpty();
    }

    @Test
    void shouldShowOnlyTheIdAndTimesWhenAShareIsAddressedToThePerson() {
        UUID received = share(admin, person);
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);

        assertThat(download(person, request).path("stores").path("support_share_received"))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.path("id").asString()).isEqualTo(received.toString());
                    assertThat(row.propertyNames()).containsExactlyInAnyOrder("id", "created_at", "expires_at");
                });
    }

    @Test
    void shouldEndTheDeliveryWhenTheAccountNoLongerHoldsAnIdentityOfThePreview() {
        var user = persistUser("delivery-linked-" + ThreadLocalRandom.current().nextLong(1_000_000L));
        long linked = accountId(user);
        // The roster creates an unclaimed account. Its first sign-in claims it, so it can download.
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", linked);
        UUID request = preview(linked, List.of());
        deliver(request).isOk().expectBody(Void.class);
        assertThat(deliveries(linked)).extracting(PersonDataDeliveryDTO::id).containsExactly(request);

        jdbc.update("DELETE FROM identity WHERE account_id=?", linked);
        UUID kept = preview(linked, List.of());
        deliver(kept).isOk().expectBody(Void.class);

        assertThat(deliveries(linked)).extracting(PersonDataDeliveryDTO::id).containsExactly(kept);
        downloadStatus(linked, request).isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldRefuseTheDeliveryWhenThePreviewNamesNoAccountOrAForeignIdentity() {
        long provider = Objects.requireNonNull(ensureGitHubProvider().getId());
        var identity = List.<Map<String, Object>>of(Map.of("providerId", provider, "subject", unlinkedUserId()));

        deliver(preview(null, identity)).isEqualTo(409).expectBody(Void.class);
        deliver(preview(person, identity)).isEqualTo(409).expectBody(Void.class);
        assertThat(deliveries(person)).isEmpty();
    }

    @Test
    void shouldEndTheDeliveryWhenThePreviewExpires() {
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);

        jdbc.update("UPDATE person_data_request SET expires_at=now()-interval '1 second' WHERE id=?", request);

        assertThat(deliveries(person)).isEmpty();
        downloadStatus(person, request).isNotFound().expectBody(Void.class);
        transactions.executeWithoutResult(status -> personData.expirePreviews());
        downloadStatus(person, request).isNotFound().expectBody(Void.class);
        deliver(request).isEqualTo(409).expectBody(Void.class);
    }

    @Test
    void shouldEndTheDeliveryWhenTheErasureStarts() {
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);

        client.post()
                .uri("/admin/person-data/{id}/erase", request)
                .headers(h -> h.setBearerAuth(admin(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("externalCopiesRemoved", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        assertThat(deliveries(person)).isEmpty();
        downloadStatus(person, request).isNotFound().expectBody(Void.class);
        assertThat(auditDetails("PERSON_DATA_ERASURE_REQUESTED", request))
                .containsExactly("{\"request\":\"" + request + "\"}");
    }

    @Test
    void shouldWithholdAnOpenDeliveryWhenAnIdentityIsRestrictedForErasure() {
        var user =
                persistUser("delivery-restricted-" + ThreadLocalRandom.current().nextLong(1_000_000L));
        long linked = accountId(user);
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", linked);
        UUID request = preview(linked, List.of());
        deliver(request).isOk().expectBody(Void.class);
        var act = PersonActFixture.self(linked);
        assertThat(delivery.render(request, act)).isPresent();

        assertThat(jdbc.update("""
                INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)
                SELECT gen_random_uuid(),provider_id,provider_user_key,provider_team_id,'ERASED'
                  FROM identity WHERE account_id=?
                """, linked)).isPositive();
        assertThat(jdbc.queryForObject("SELECT status FROM account WHERE id=?", String.class, linked))
                .isEqualTo("ACTIVE");
        assertThat(delivery.render(request, act)).isEmpty();
        assertThat(delivery.deliveries(act)).isEmpty();
    }

    @Test
    void shouldRefuseTheDeliveryWhenTheAccountCannotSignIn() {
        UUID request = previewPerson();

        jdbc.update("UPDATE account SET status='BLOCKED' WHERE id=?", person);

        deliver(request).isEqualTo(409).expectBody(Void.class);
        assertThat(exportEvents()).isZero();
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", person);
        deliver(request).isOk().expectBody(Void.class);
    }

    @Test
    void shouldKeepNeitherTheDeliveryNorItsAuditEntryWhenTheDeliveryRollsBack() {
        UUID request = previewPerson();

        transactions.executeWithoutResult(status -> {
            delivery.deliver(request, admin);
            status.setRollbackOnly();
        });

        assertThat(personData.get(request).request().getDeliveredAt()).isNull();
        assertThat(exportEvents()).isZero();
        deliver(request).isOk().expectBody(Void.class);
        assertThat(auditDetails("PERSON_DATA_EXPORTED", request))
                .containsExactly("{\"request\":\"" + request + "\",\"first\":true}");
    }

    /**
     * The journal exports a research release fact while the person's mapping to that release exists. A download after
     * the mapping is erased omits it, although the preview froze it (the personal-data map, privacy_journal row).
     */
    @Test
    void shouldOmitAResearchReleaseWhenItsMappingWasErasedAfterThePreview() {
        UUID release = UUID.randomUUID();
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            // The replica role skips foreign keys, not CHECK constraints: a linked subject needs a grant and a key.
            rows.insert(
                    "research_disclosure_subject",
                    Map.of(
                            "disclosure_id",
                            release,
                            "account_id",
                            person,
                            "grant_decision_id",
                            ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                            "participant_key",
                            "p_" + "a".repeat(26)));
            rows.insert("privacy_journal", Map.of("entry_id", release, "kind", "RESEARCH_DATASET_RELEASED"));
        });
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);
        assertThat(download(person, request)
                        .path("stores")
                        .path("privacy_journal")
                        .toString())
                .contains(release.toString());

        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            jdbc.update("DELETE FROM research_disclosure_subject WHERE disclosure_id=?", release);
        });

        assertThat(download(person, request)
                        .path("stores")
                        .path("privacy_journal")
                        .toString())
                .doesNotContain(release.toString());
    }

    @Test
    void shouldRefuseTheDeliveryWhenTheCallerIsNotAnInstanceAdmin() {
        UUID request = previewPerson();

        client.post()
                .uri("/admin/person-data/{id}/delivery", request)
                .headers(h -> h.setBearerAuth(member(person)))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(deliveries(person)).isEmpty();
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

    private List<JsonNode> storesForTheAdmin(UUID request) {
        return answerToTheAdmin(request).path("stores").valueStream().toList();
    }

    private String stateForTheAdmin(UUID request, String name) {
        return storesForTheAdmin(request).stream()
                .filter(store -> store.path("name").asString().equals(name))
                .map(store -> store.path("state").asString())
                .findFirst()
                .orElseThrow();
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

    private StatusAssertions deliver(UUID request) {
        return client.post()
                .uri("/admin/person-data/{id}/delivery", request)
                .headers(h -> h.setBearerAuth(admin(admin)))
                .exchange()
                .expectStatus();
    }

    private List<PersonDataDeliveryDTO> deliveries(long account) {
        return Objects.requireNonNull(client.get()
                .uri("/user/person-data-deliveries")
                .headers(h -> h.setBearerAuth(member(account)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBodyList(PersonDataDeliveryDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private JsonNode download(long account, UUID request) {
        return Objects.requireNonNull(downloadStatus(account, request)
                .isOk()
                .expectBody(JsonNode.class)
                .returnResult()
                .getResponseBody());
    }

    private StatusAssertions downloadStatus(long account, UUID request) {
        return client.get()
                .uri("/user/person-data-deliveries/{id}/download", request)
                .headers(h -> h.setBearerAuth(member(account)))
                .exchange()
                .expectStatus();
    }

    private void slackMessage(String ts, String text) {
        jdbc.update("""
                INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts,
                                           author_account_id, text, ingested_at)
                VALUES (?, ?, ?, ?, ?, ?, now())
                """, workspace.getId(), TEAM, CHANNEL, ts, person, text);
    }

    private UUID share(long sharer, long reader) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO support_share (id, account_id, recipient_account_id, workspace_id, turn_id, created_at,
                                           expires_at)
                VALUES (?, ?, ?, ?, ?, now(), now() + interval '7 days')
                """, id, sharer, reader, workspace.getId(), UUID.randomUUID());
        return id;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new IllegalStateException("The preview did not run");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** A GitHub user id that no account links. */
    private static String unlinkedUserId() {
        return Long.toString(900_000_000L + ThreadLocalRandom.current().nextLong(100_000_000L));
    }

    private static String admin(long account) {
        return "mock-jwt-admin-" + account;
    }

    private static String member(long account) {
        return "mock-jwt-member-" + account;
    }
}
