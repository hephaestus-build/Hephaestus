package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingOrigins;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.history.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.runs.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

class DeliveredFeedbackIntegrationTest extends AbstractCheckAdmissionIntegrationTest {
    @MockitoBean
    PersonalSessionOperations sessions;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitored;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ItemPlans plans;

    @Autowired
    ItemSends sends;

    @Autowired
    List<PersonDataCatalog.ConversationStores> catalogs;

    @Autowired
    TogetherCalls together;

    @Autowired
    FindingRepository findings;

    @Autowired
    FindingOrigins origins;

    @Autowired
    LearningEntries learning;

    @Autowired
    JsonMapper json;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    WebTestClient http;

    @Autowired
    private FeedbackExportAdapter exports;

    @Autowired
    private ReviewFeedbackRepository records;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldShowOnlyTheAuthorsConfirmedAnswerAndKeepItsResponseOnTheFinding(@Autowired CheckRepository checks)
            throws Exception {
        databaseTestUtils.cleanDatabase();
        var scenario = monitored.of(data.scenario());
        long ws = scenario.workspace().getId();
        long author = Objects.requireNonNull(scenario.account().getId());
        long item = scenario.item().getId();
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", author);
        jdbc.update("""
                UPDATE github.connected_repository SET visibility_class = 'WORKSPACE', proof_state = 'PROVEN',
                    proof_reason = 'PUBLIC_ON_PROVIDER', repository_visibility_confirmed_at = statement_timestamp(),
                    public_observation_at = statement_timestamp(), %s
                WHERE workspace_id = ?
                """.formatted(WITH_CURRENT_ACCESS), ws);
        var pending = admissions.pending(scenario, Instant.now().minusSeconds(10), author, "commit-1");
        admissions.running(pending);
        when(runtime.activeJobIds(ws, pending.review().getId())).thenReturn(Set.of(pending.jobId()));
        var check = admissions
                .admit(pending, admissions.candidate(pending, CheckOutcome.NOT_MET))
                .getFirst();
        var finding = findings.findSeen(ws, List.of(check)).getFirst();
        var root = "/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/feedback";
        var token = ReviewIntegrationData.memberToken(scenario);
        page(root, token).jsonPath("$").isEmpty();
        onItem(root, token, item).jsonPath("$").isEmpty();

        var entry = new EntryKey(finding.requireProblemId(), People.person(author), Place.PRIVATE);
        data.found(checks.findById(check).orElseThrow(), finding, ItemPlans.Told.inPrivate(entry.person()));
        page(root, token).jsonPath("$").isEmpty();
        String words = "In src/Main.java, check the changed branch on line 1.";
        var entries = data.answer(ws, author, item, entry, words, together, sessions);
        var reviewId = pending.review().getId();
        var facts = transactions.execute(status -> {
            owners.ofWorkspaceJob(ws);
            assertThat(records.deliveredReviews(ws, item, author)).containsExactly(reviewId);
            assertThat(records.deliveredReviews(ws, item, null)).isEmpty();
            var origin = origins.of(ws, author, List.of(finding.getId())).get(finding.getId());
            assertThat(learning.withIds(ws, Objects.requireNonNull(origin).practices()))
                    .as("the practice that the Finding rests on")
                    .extracting(LearningEntries.Entry::key)
                    .containsExactly(scenario.practice().key());
            return records.facts(ws, List.of(reviewId), author);
        });
        assertThat(ReviewFeedbackRead.outcome(Objects.requireNonNull(facts), true))
                .isEqualTo(FeedbackAfterReviewDTO.Outcome.FEEDBACK);
        assertThat(ReviewFeedbackRead.outcome(facts, false)).isNotEqualTo(FeedbackAfterReviewDTO.Outcome.FEEDBACK);

        // One Finding is no recurring feedback, so the page has no card for it.
        page(root, token).jsonPath("$").isEmpty();
        card(root, token, finding.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.copyState")
                .isEqualTo("NONE");
        card(root, token, UUID.randomUUID()).expectStatus().isNotFound();
        assertResponseAccess(root, token, ws, author, finding.getId());
        assertOnItem(root, token, scenario, finding.getId(), reviewId);
        assertDisputes(root, token, ws, author, finding.getId());
        var spoken = entries.deepCopy();
        entries.removeAll();
        transactions.executeWithoutResult(status -> {
            owners.ofJob(author);
            var received = exports.received(author);
            assertThat(received).singleElement().satisfies(row -> {
                assertThat(row.findingId()).isEqualTo(finding.getId());
                assertThat(row.place()).isEqualTo("PRIVATE");
            });
            assertThat(json.writeValueAsString(received)).doesNotContain(words);
        });
        card(root, token, finding.getId()).expectStatus().isNotFound();
        onItem(root, token, item).jsonPath("$").isEmpty();
        http.get()
                .uri(root + "/" + finding.getId() + "/response")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNotFound();

        entries.addAll(spoken);
        card(root, token, finding.getId()).expectStatus().isOk();
        plans.disputeDecided(
                ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(entry.problem(), ItemPlans.Became.WITHDRAWN)));
        card(root, token, finding.getId()).expectStatus().isNotFound();
        onItem(root, token, item).jsonPath("$").isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"GITHUB,review:8,discussion_r8", "GITLAB,note:9,note_9"})
    void shouldGiveThePersonAndTheAdministratorTheAddressOfTheComment(String tool, String receipt, String fragment) {
        databaseTestUtils.cleanDatabase();
        var seed = data.scenario();
        var scenario = tool.equals("GITLAB") ? monitored.ofGitLab(seed) : monitored.of(seed);
        long ws = scenario.workspace().getId();
        long author = Objects.requireNonNull(scenario.account().getId());
        long item = scenario.item().getId();
        var entry = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        var seen = plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review:1",
                "commit-1",
                List.of(PlanUpdates.said(entry.problem(), ItemPlans.Told.onWork(entry.person()))));
        var words = "Check this branch.";
        assertThat(sends.send(
                        ws,
                        item,
                        new ItemSends.Send(
                                "w1",
                                Sessions.shared(item),
                                Intent.Kind.TELL,
                                List.of(entry),
                                List.of(),
                                seen,
                                words,
                                List.of(),
                                Map.of(entry, words),
                                Set.of())))
                .isInstanceOf(Answer.Done.class);
        sends.receipt(ws, item, "w1", receipt, List.of());
        String page = jdbc.queryForObject(
                tool.equals("GITLAB")
                        ? "SELECT web_url FROM gitlab.merge_request"
                        : "SELECT html_url FROM github.pull_request",
                String.class);

        var person = new PersonScope(author, List.of(), List.of());
        var store = catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(one -> one.store().equals("send_intent"))
                .map(PersonDataCatalog.Store.class::cast)
                .findFirst()
                .orElseThrow();
        transactions.executeWithoutResult(_ -> {
            owners.ofJob(author);
            var selected = store.select(person);
            assertThat(store.export(selected, person)).singleElement().satisfies(row -> {
                assertThat(row.required("receipt").asString()).isEqualTo(receipt);
                assertThat(row.required("link").asString()).isEqualTo(page + "#" + fragment);
            });
            assertThat(store.externalDeliveries(selected))
                    .containsExactly(new ExternalDelivery(ws, page + "#" + fragment));
        });

        // A member who can read the same work is not told here, so their export must not name the comment.
        var colleague = new PersonScope(data.member(ws).getId(), List.of(), List.of());
        transactions.executeWithoutResult(_ -> {
            owners.ofJob(Objects.requireNonNull(colleague.accountId()));
            var selected = store.select(colleague);
            assertThat(store.export(selected, colleague)).isEmpty();
            assertThat(store.externalDeliveries(selected)).isEmpty();
        });
    }

    private void assertDisagrees(String root, String token, UUID finding) {
        http.get()
                .uri(root + "/" + finding + "/response")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("DISAGREE");
    }

    private void assertDisputes(String root, String token, long ws, long author, UUID finding) throws Exception {
        // Two clicks at the same time open one Dispute.
        try (var clicks = Executors.newVirtualThreadPerTaskExecutor()) {
            var sent = new ArrayList<Future<?>>();
            for (int click = 0; click < 4; click++)
                sent.add(clicks.submit(() -> put(root, token, finding, "It is tested elsewhere.")));
            for (var click : sent) click.get();
        }
        disagree(root, token, finding, "It is tested elsewhere.");
        assertDisagrees(root, token, finding);
        assertThat(disputes(ws))
                .containsExactly(Map.of(
                        "finding_version_id", finding, "created_by_id", author, "reason", "It is tested elsewhere."));
        http.delete()
                .uri(root + "/" + finding + "/response")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .doesNotExist();
        assertThat(disputes(ws)).isEmpty();

        // A decision ends the disagreement, and it stays in the Review.
        disagree(root, token, finding, "It is tested elsewhere.");
        data.keepDisputed(ws, author);
        http.get()
                .uri(root + "/" + finding + "/response")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .doesNotExist();
        assertThat(disputes(ws)).hasSize(1);
    }

    private void disagree(String root, String token, UUID finding, String reason) {
        put(root, token, finding, reason).expectStatus().isOk();
    }

    private WebTestClient.ResponseSpec put(String root, String token, UUID finding, String reason) {
        return http.put()
                .uri(root + "/" + finding + "/response")
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("resolution", "DISAGREE", "comment", reason))
                .exchange();
    }

    private List<Map<String, @Nullable Object>> disputes(long ws) {
        return WorkFixtures.inWorkspace(
                ws,
                () -> jdbc.queryForList(
                        "SELECT finding_version_id,created_by_id,reason FROM reviews.dispute WHERE workspace_id=?",
                        ws));
    }

    private void assertResponseAccess(String root, String token, long ws, long author, UUID finding) {
        String route = root + "/" + finding + "/response";
        http.get().uri(route).exchange().expectStatus().isUnauthorized();
        var other = data.member(ws);
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", other.getId());
        // Without an identity in a tool, an account cannot answer at all.
        jdbc.update("""
                INSERT INTO identity(organization_id,account_id,server_id,provider_user_key,provider_team_id,linked_via)
                SELECT organization_id,?,server_id,'424242',provider_team_id,'MANUAL' FROM identity WHERE account_id=?
                """, other.getId(), author);
        var otherToken = "mock-jwt-member-" + other.getId();
        http.get()
                .uri(route)
                .headers(h -> h.setBearerAuth(otherToken))
                .exchange()
                .expectStatus()
                .isNotFound();
        http.put()
                .uri(route)
                .headers(h -> h.setBearerAuth(otherToken))
                .bodyValue(Map.of("resolution", "DISAGREE", "removeComment", true))
                .exchange()
                .expectStatus()
                .isNotFound();
        assertThat(disputes(ws)).isEmpty();
        http.put()
                .uri(route)
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("resolution", "ADDRESSED", "removeComment", true))
                .exchange()
                .expectStatus()
                .isBadRequest();
        http.put()
                .uri(route)
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("resolution", "ADDRESSED", "usefulness", "HELPFUL"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("ADDRESSED")
                .jsonPath("$.usefulness")
                .isEqualTo("HELPFUL")
                .jsonPath("$.createdAt")
                .exists();
        http.delete()
                .uri(route)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .doesNotExist()
                .jsonPath("$.usefulness")
                .doesNotExist()
                .jsonPath("$.comment")
                .doesNotExist()
                .jsonPath("$.createdAt")
                .exists();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_response WHERE workspace_id=? AND finding_version_id=?",
                        Integer.class,
                        ws,
                        finding))
                .isEqualTo(2);
    }

    private WebTestClient.ResponseSpec card(String root, String token, UUID id) {
        return http.get()
                .uri(root + "/" + id + "/card")
                .headers(h -> h.setBearerAuth(token))
                .exchange();
    }

    private void assertOnItem(
            String root, String token, ReviewIntegrationData.Scenario scenario, UUID finding, UUID review) {
        long item = scenario.item().getId();
        onItem(root, token, item)
                .jsonPath("$.length()")
                .isEqualTo(1)
                .jsonPath("$[0].reviewId")
                .isEqualTo(review.toString())
                .jsonPath("$[0].feedback.id")
                .isEqualTo(finding.toString())
                .jsonPath("$[0].feedback.destination")
                .isEqualTo("CONVERSATION");
        onItem(root, token, data.onOtherWork(scenario).item().getId())
                .jsonPath("$")
                .isEmpty();
        long ws = scenario.workspace().getId();
        long admin = Objects.requireNonNull(data.member(ws).getId());
        jdbc.update("UPDATE account SET status='ACTIVE' WHERE id=?", admin);
        jdbc.update("UPDATE membership SET role='ADMIN' WHERE workspace_id=? AND account_id=?", ws, admin);
        onItem(root, "mock-jwt-member-" + admin, item).jsonPath("$").isEmpty();
    }

    private WebTestClient.BodyContentSpec onItem(String root, String token, long item) {
        return http.get()
                .uri(root.replace("/feedback", "/items/" + item + "/feedback"))
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }

    private WebTestClient.BodyContentSpec page(String root, String token) {
        return http.get()
                .uri(root + "/practice-page")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody();
    }
}
