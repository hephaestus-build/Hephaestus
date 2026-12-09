package de.tum.cit.aet.hephaestus.practices.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecision;
import de.tum.cit.aet.hephaestus.practices.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

@WithAdminUser
class FeedbackFlagControllerIntegrationTest extends AbstractFeedbackIntegrationTest {

    @Autowired
    WebTestClient client;

    @Autowired
    JdbcClient sql;

    @Test
    void shouldSendToThePreviewedReadersAndKeepTheFeedbackStateWhenTheFlagHasANote() {
        UUID id = delivered();
        long reader = member("Alex Reader", "ADMIN");
        preview(id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.name == 'Alex Reader')].id")
                .isEqualTo(List.of(Long.toString(reader)));
        send(id, Map.of("note", "This cites the wrong file. The practice requires this.", "readerIds", readerWireIds()))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.note")
                .isEqualTo("This cites the wrong file.")
                .jsonPath("$.flaggedAt")
                .exists()
                .jsonPath("$.readers[?(@ == 'Alex Reader')]")
                .exists();
        assertThat(storedReaders(id)).containsExactlyElementsOf(readerIds());
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, id))
                .isEqualTo("DELIVERED");
        assertThat(responses.findCurrent(workspace.getId(), id)).isEmpty();
    }

    @Test
    void shouldStoreNoNoteWhenTheDeveloperSendsOnlyTheReaderIds() {
        UUID id = delivered();
        send(id, Map.of("readerIds", readerWireIds()))
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.note")
                .doesNotExist();
        assertThat(jdbc.queryForList("SELECT note FROM feedback_flag WHERE feedback_id=?", id))
                .singleElement()
                .satisfies(row -> assertThat(row.get("note")).isNull());
    }

    @Test
    void shouldRefuseAStalePreviewWhenAnAdminIsDemoted() {
        UUID id = delivered();
        long demoted = member("Alex Reader", "ADMIN");
        var seen = readerWireIds();
        setRole(demoted, "MEMBER");
        expectReadersChanged(send(id, Map.of("readerIds", seen)));
        assertNoFlag(id);
    }

    @Test
    void shouldWaitForAConcurrentDemotionAndRefuseTheStalePreview() throws Exception {
        UUID id = delivered();
        long demoted = member("Alex Reader", "ADMIN");
        var seen = readerWireIds();
        expectReadersChanged(sendWhileMembershipChanges(id, seen, () -> setRole(demoted, "MEMBER")));
        assertNoFlag(id);
    }

    @Test
    void shouldRefuseThePreviewWhenAConcurrentChangeReplacesAnAdmin() throws Exception {
        UUID id = delivered();
        long replacement = member("Morgan Reader", "MEMBER");
        var seen = readerWireIds();
        long demoted = member("Alex Reader", "ADMIN");
        expectReadersChanged(sendWhileMembershipChanges(id, seen, () -> {
            setRole(demoted, "MEMBER");
            setRole(replacement, "ADMIN");
        }));
        assertNoFlag(id);
    }

    private WebTestClient.ResponseSpec sendWhileMembershipChanges(UUID id, List<String> seen, Runnable change)
            throws Exception {
        var demotion = new TransactionTemplate(transactionManager);
        var send = Objects.requireNonNull(demotion.execute(status -> {
            long blocker = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Long.class));
            change.run();
            var pending = CompletableFuture.supplyAsync(() -> send(id, Map.of("readerIds", seen)));
            // This read needs a distinct connection to observe the request waiting on the membership
            // lock.
            var observer = new TransactionTemplate(transactionManager);
            observer.setPropagationBehaviorName("PROPAGATION_REQUIRES_NEW");
            await().atMost(Duration.ofSeconds(4))
                    .until(() -> Boolean.TRUE.equals(
                            observer.execute(ignored -> jdbc.queryForObject("""
                                SELECT EXISTS (SELECT 1 FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))
                                """, Boolean.class, blocker))));
            return pending;
        }));
        return send.get(5, TimeUnit.SECONDS);
    }

    @Test
    void shouldClearTheNoteAndAllowAnotherFlagWhenTheDeveloperWithdraws() {
        UUID id = delivered();
        var readers = readerWireIds();
        send(id, Map.of("readerIds", readers, "note", "Clear this."))
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        withdrawFeedback(id);
        client.delete()
                .uri(route(id))
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(jdbc.queryForList("SELECT note, withdrawn_at FROM feedback_flag WHERE feedback_id=?", id))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.get("note")).isNull();
                    assertThat(row.get("withdrawn_at")).isNotNull();
                });
        current(id).expectStatus().isOk().expectBody().jsonPath("$.flag").doesNotExist();

        UUID another = delivered();
        send(another, Map.of("readerIds", readers)).expectStatus().isOk().expectBody(Void.class);
        client.delete()
                .uri(route(another))
                .headers(h -> h.setBearerAuth(token()))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        send(another, Map.of("readerIds", readers)).expectStatus().isOk().expectBody(Void.class);
        assertThat(jdbc.queryForList(
                        "SELECT id FROM feedback_flag WHERE feedback_id=? AND withdrawn_at IS NULL", another))
                .hasSize(1);
    }

    @Test
    void shouldRefuseUndeliveredWithdrawnForeignAndTeamFeedback() {
        var readers = Map.of("readerIds", readerWireIds());
        UUID undelivered = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null)
                .getId();
        UUID withdrawn = delivered();
        withdrawFeedback(withdrawn);
        UUID foreign = delivered();
        long other = member("Other developer", "MEMBER");
        jdbc.update("UPDATE feedback SET person_account_id=? WHERE id=?", other, foreign);
        UUID teamFeedback = delivered();
        var teamRows = new TeamReviewRows(sql);
        teamRows.readBy(reviewId, teamRows.team(workspace.getId(), other));
        send(teamFeedback, readers).expectStatus().isNotFound().expectBody(Void.class);
        teamRows.audience(reviewId, ReviewAudience.PERSONAL, null);

        send(undelivered, readers).expectStatus().isNotFound().expectBody(Void.class);
        send(withdrawn, readers).expectStatus().isEqualTo(409).expectBody(Void.class);
        send(foreign, readers).expectStatus().isNotFound().expectBody(Void.class);
        for (UUID id : List.of(undelivered, withdrawn, foreign, teamFeedback)) {
            assertNoFlag(id);
        }
    }

    @Test
    void shouldExplainThatNewerFeedbackReplacedThePracticePageCard() {
        UUID id = piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.REPLACED, AT)
                .getId();
        send(id, Map.of("readerIds", List.of()))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("Newer feedback replaced this feedback.");
        assertNoFlag(id);
    }

    @Test
    void shouldRefuseToSendWhenTheWorkspaceHasNoReaders() {
        UUID id = delivered();
        jdbc.update("UPDATE membership SET role='MEMBER' WHERE workspace_id=?", workspace.getId());
        preview(id).expectStatus().isOk().expectBody().jsonPath("$").isEmpty();
        send(id, Map.of("readerIds", List.of()))
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("No workspace admins can read this flag.");
        assertNoFlag(id);
    }

    @Test
    void shouldIdentifyTheDeveloperAsAReaderWhenTheyAreAnAdmin() {
        UUID id = delivered();
        preview(id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.id == '%s')].self".formatted(developerId))
                .isEqualTo(List.of(true));
        send(id, Map.of("readerIds", readerWireIds())).expectStatus().isOk().expectBody(Void.class);
        assertThat(storedReaders(id)).contains(developerId);
        current(id)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.flag.readers[?(@ == 'you')]")
                .exists();
    }

    private UUID delivered() {
        return piece(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, AT)
                .getId();
    }

    private long member(String name, String role) {
        long id = Objects.requireNonNull(persistAccount(name).getId());
        jdbc.update("""
            INSERT INTO membership(workspace_id,account_id,role,joined_at,review_selected,hidden,public_activity_seen)
            VALUES (?,?,?,now(),false,false,false)
            """, workspace.getId(), id, role);
        return id;
    }

    private void setRole(long accountId, String role) {
        jdbc.update(
                "UPDATE membership SET role=? WHERE workspace_id=? AND account_id=?",
                role,
                workspace.getId(),
                accountId);
    }

    private void withdrawFeedback(UUID id) {
        decisions.saveAndFlush(FeedbackDecision.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspace.getId())
                .feedbackId(id)
                .action(FeedbackDecisionAction.WITHDRAW)
                .actorAccountId(developerId)
                .decidedAt(AT)
                .build());
    }

    private List<Long> readerIds() {
        return jdbc.queryForList("""
            SELECT m.account_id FROM membership m JOIN account a ON a.id=m.account_id
             WHERE m.workspace_id=? AND m.left_at IS NULL AND a.status='ACTIVE' AND m.role IN ('ADMIN','OWNER')
             ORDER BY m.account_id
            """, Long.class, workspace.getId()).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private List<Long> storedReaders(UUID id) {
        return jdbc.queryForList("""
            SELECT r.account_id FROM feedback_flag_reader r JOIN feedback_flag f ON f.id=r.flag_id
             WHERE f.feedback_id=? ORDER BY r.account_id
            """, Long.class, id).stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private List<String> readerWireIds() {
        return readerIds().stream().map(String::valueOf).toList();
    }

    private void assertNoFlag(UUID id) {
        assertThat(jdbc.queryForList("SELECT id FROM feedback_flag WHERE feedback_id=?", id))
                .isEmpty();
    }

    private static void expectReadersChanged(WebTestClient.ResponseSpec response) {
        response.expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("The readers changed. Check them again.");
    }

    private WebTestClient.ResponseSpec preview(UUID id) {
        return client.get()
                .uri(route(id) + "/readers")
                .headers(h -> h.setBearerAuth(token()))
                .exchange();
    }

    private WebTestClient.ResponseSpec current(UUID id) {
        return client.get()
                .uri(route(id))
                .headers(h -> h.setBearerAuth(token()))
                .exchange();
    }

    private WebTestClient.ResponseSpec send(UUID id, Map<String, ?> body) {
        return client.put()
                .uri(route(id))
                .headers(h -> h.setBearerAuth(token()))
                .bodyValue(body)
                .exchange();
    }

    private String route(UUID id) {
        return "/workspaces/" + workspace.getWorkspaceSlug() + "/practices/feedback/" + id + "/flag";
    }

    private String token() {
        return "mock-jwt-member-" + developerId;
    }
}
