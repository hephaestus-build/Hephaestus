package de.tum.cit.aet.hephaestus.core.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.privacy.PersonDataDeliveryController.PersonDataDeliveryDTO;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.workspace.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspace.AccountType;
import de.tum.cit.aet.hephaestus.workspace.Membership;
import de.tum.cit.aet.hephaestus.workspace.Workspace;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.StatusAssertions;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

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
    private SlackMessageRepository slackMessages;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PersonDataDelivery delivery;

    @Autowired
    private ReviewIntegrationData reviews;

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

        deliver(request)
                .isOk()
                .expectBody()
                .jsonPath("$.deliveredAt")
                .exists()
                .jsonPath("$.stores")
                .doesNotExist();

        assertThat(deliveries(person)).extracting(PersonDataDeliveryDTO::id).containsExactly(request);
        assertThat(download(person, request).path("stores").path("slack_message"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("text").asString()).isEqualTo("Text written in Slack"));
        downloadStatus(admin, request).isNotFound().expectBody(Void.class);
        long other = Objects.requireNonNull(persistAccount("Another person").getId());
        downloadStatus(other, request).isNotFound().expectBody(Void.class);
        assertThat(deliveries(admin)).extracting(PersonDataDeliveryDTO::id).doesNotContain(request);
        assertThat(deliveries(other)).isEmpty();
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

    @Test
    void shouldLeaveOutTheFlagReaderKeyAfterTheReaderIsDemoted() {
        var flagged = flaggedFeedback();
        workspaceMembershipService.createMembership(flagged.workspace(), person, Membership.WorkspaceRole.ADMIN);
        jdbc.update(
                "INSERT INTO feedback_flag_reader (flag_id, workspace_id, account_id) VALUES (?,?,?)",
                flagged.id(),
                flagged.workspace().getId(),
                person);
        UUID request = previewPerson();
        deliver(request).isOk().expectBody(Void.class);
        assertThat(download(person, request).path("stores").path("feedback_flag_reader"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("flag_id").asString())
                        .isEqualTo(flagged.id().toString()));

        jdbc.update(
                "UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?",
                flagged.workspace().getId(),
                person);

        assertThat(download(person, request).path("stores").path("feedback_flag_reader"))
                .isEmpty();
        var selected = personData.selections(personData.get(request).request());
        assertThat(Objects.requireNonNull(selected.get("feedback_flag_reader")).rows())
                .hasSize(1);
    }

    @Test
    void shouldKeepTheDevelopersOwnFlagReaderKeyAfterDemotionAndWithdrawal() {
        var flagged = flaggedFeedback();
        long developer = flagged.developerId();
        long workspaceId = flagged.workspace().getId();
        jdbc.update(
                "INSERT INTO feedback_flag_reader (flag_id, workspace_id, account_id) VALUES (?,?,?)",
                flagged.id(),
                workspaceId,
                developer);
        UUID request = preview(developer, List.of());
        deliver(request).isOk().expectBody(Void.class);

        jdbc.update(
                "UPDATE membership SET role='MEMBER' WHERE workspace_id=? AND account_id=?", workspaceId, developer);
        assertThat(download(developer, request).path("stores").path("feedback_flag_reader"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("flag_id").asString())
                        .isEqualTo(flagged.id().toString()));

        jdbc.update(
                "UPDATE feedback_flag SET withdrawn_at=now(),note=NULL WHERE workspace_id=? AND id=?",
                workspaceId,
                flagged.id());
        assertThat(download(developer, request).path("stores").path("feedback_flag_reader"))
                .singleElement()
                .satisfies(row -> assertThat(row.path("flag_id").asString())
                        .isEqualTo(flagged.id().toString()));
    }

    @Test
    void shouldLeaveOutAnotherPersonsFlagWhenTheCaptureCopiedTheRecipientsData() {
        var flagged = flaggedFeedback();
        var provider = ensureGitHubProvider();
        String subject = Long.toString(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        jdbc.update(
                "INSERT INTO identity (account_id, provider_id, provider_user_key, linked_via) VALUES (?,?,?,'MANUAL')",
                person,
                provider.getId(),
                subject);
        jdbc.update("""
            UPDATE review_item SET detail=detail || jsonb_build_object(
                'custody',jsonb_build_object('sourceJobIds',jsonb_build_array(CAST(? AS text))))
            WHERE workspace_id=? AND review_id=?
            """, UUID.randomUUID(), flagged.workspace().getId(), flagged.reviewId());
        jdbc.update("""
            INSERT INTO review_item_copied_identity
                (workspace_id,review_id,practice_id,item_id,provider_type,provider_origin,subject)
            SELECT workspace_id,review_id,practice_id,item_id,'GITHUB','https://github.com',?
            FROM review_item WHERE workspace_id=? AND review_id=?
            """, subject, flagged.workspace().getId(), flagged.reviewId());

        UUID request = previewPerson();
        var selected = personData.selections(personData.get(request).request());
        assertThat(Objects.requireNonNull(selected.get("feedback_flag")).rows())
                .singleElement()
                .satisfies(row -> assertThat(row.columns().get("id"))
                        .isEqualTo(flagged.id().toString()));
        deliver(request).isOk().expectBody(Void.class);

        assertThat(download(person, request).path("stores").path("feedback_flag"))
                .isEmpty();
    }

    private FlaggedFeedback flaggedFeedback() {
        var scenario = reviews.scenario();
        var result = reviews.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = UUID.randomUUID();
        long ws = scenario.workspace().getId();
        jdbc.update("""
            INSERT INTO feedback (id,workspace_id,review_id,item_id,person_account_id,destination,state,body,
                created_at,delivered_at)
            VALUES (?,?,?,?,?,'PRACTICE_PAGE','DELIVERED','Add a focused test.',now(),now())
            """, feedback, ws, result.getReviewId(), result.getItemId(), result.getDeveloperId());
        jdbc.update("""
            INSERT INTO feedback_basis (id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES (gen_random_uuid(),?,?,?,?,0)
            """, ws, feedback, result.getId(), result.getDeveloperId());
        var flag = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO feedback_flag (id,workspace_id,feedback_id,note,created_at,reader_count)
            VALUES (?,?,?,'Check this feedback.',now(),1)
            """, flag, ws, feedback);
        return new FlaggedFeedback(
                scenario.workspace(), result.getReviewId(), flag, Objects.requireNonNull(result.getDeveloperId()));
    }

    private record FlaggedFeedback(Workspace workspace, UUID reviewId, UUID id, long developerId) {}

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
