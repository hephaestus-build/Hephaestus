package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures.WITH_CURRENT_ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentoring.adapter.FeedbackExportAdapter;
import de.tum.cit.aet.hephaestus.mentoring.runtime.PersonalSessionOperations;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.together.TogetherCalls;
import de.tum.cit.aet.hephaestus.practices.practice.settings.PracticeSettingsFixtures;
import de.tum.cit.aet.hephaestus.reviews.check.CheckMarkService;
import de.tum.cit.aet.hephaestus.reviews.problem.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractCheckAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.dto.FeedbackAfterReviewDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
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
    TogetherCalls together;

    @Autowired
    FindingRepository findings;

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
    void shouldShowOnlyTheAuthorsConfirmedAnswerAndKeepItsResponseOnTheFinding(@Autowired CheckMarkService marks) {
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
        PracticeSettingsFixtures.automaticWithWorkCopy(ws);
        jdbc.update(
                "UPDATE practice SET feedback_mode='AUTOMATIC' WHERE workspace_id=? AND id=?",
                ws,
                scenario.practice().getId());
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

        var entry = plans.picture(ws, item).entries().stream()
                .filter(row -> row.key().place() == Place.PRIVATE)
                .findFirst()
                .orElseThrow()
                .key();
        assertThat(entry.problem()).isEqualTo(finding.requireProblemId());
        var personal = Sessions.personal(ws, author);
        var take = json.createObjectNode()
                .put("item", Long.toString(item))
                .put("personal", personal)
                .put("token", "answer")
                .put("asked", true);
        take.putArray("entries").add(entry.text());
        var taken = together.call(ws, personal, "take", "take-1", take, null);
        assertThat(taken.required("evidence")).hasSize(1);
        String words = "In src/Main.java, check the changed branch on line 1.";
        UUID receipt = UUID.randomUUID();
        var spoken = json.createObjectNode()
                .put("item", Long.toString(item))
                .put("personal", personal)
                .put("token", "answer")
                .put("outcome", "said")
                .put("text", words)
                .put("receipt", receipt.toString());
        together.call(ws, personal, "spoken", "spoken-1", spoken, null);
        var reviewId = pending.review().getId();
        var facts = transactions.execute(status -> {
            owners.ofWorkspaceJob(ws);
            assertThat(records.deliveredReviews(ws, item, author)).containsExactly(reviewId);
            assertThat(records.deliveredReviews(ws, item, null)).isEmpty();
            return records.facts(ws, List.of(reviewId), author);
        });
        assertThat(ReviewFeedbackRead.outcome(Objects.requireNonNull(facts), true))
                .isEqualTo(FeedbackAfterReviewDTO.Outcome.FEEDBACK);
        assertThat(ReviewFeedbackRead.outcome(facts, false)).isNotEqualTo(FeedbackAfterReviewDTO.Outcome.FEEDBACK);
        var query = json.createObjectNode().put("op", "timeline").put("section", "entries");
        query.putArray("ids").add(receipt.toString());
        var transcript = json.createObjectNode();
        var entries = transcript.putArray("entries");
        entries.addObject()
                .put("id", receipt.toString())
                .put("kind", "ANSWER")
                .put("surface", "APP")
                .put("text", words)
                .put("createdAt", Instant.now().toString())
                .put("deleted", false);
        when(sessions.inspect(ws, author, query)).thenReturn(transcript);
        page(root, token)
                .jsonPath("$[0].readAt")
                .isEmpty()
                .jsonPath("$[0].id")
                .isEqualTo(finding.getId().toString())
                .jsonPath("$[0].body")
                .isEqualTo(words)
                .jsonPath("$[0].evidence[0].checkId")
                .isEqualTo(check.toString());
        page(root, token).jsonPath("$[0].readAt").isNotEmpty();
        card(root, token, finding.getId())
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.copyState")
                .isEqualTo("NONE");
        card(root, token, UUID.randomUUID()).expectStatus().isNotFound();
        http.put()
                .uri(root + "/" + finding.getId() + "/response")
                .headers(h -> h.setBearerAuth(token))
                .bodyValue(Map.of("resolution", "DISAGREE"))
                .exchange()
                .expectStatus()
                .isOk();
        page(root, token).jsonPath("$[0].response.resolution").isEqualTo("DISAGREE");
        var detail = root.replace("/feedback", "/checks/") + check;
        http.get()
                .uri(detail)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback[0].id")
                .isEqualTo(finding.getId().toString())
                .jsonPath("$.feedback[0].response.resolution")
                .isEqualTo("DISAGREE")
                .jsonPath("$.feedback[0].copies")
                .isEmpty();
        var mark = marks.create(ws, check, CheckMarkKind.INCORRECT, author, "The test is in a different file.");
        page(root, token).jsonPath("$").isEmpty();
        card(root, token, finding.getId()).expectStatus().isNotFound();
        assertThat(plans.picture(ws, item).entries())
                .filteredOn(row -> row.key().equals(entry))
                .singleElement()
                .satisfies(row -> assertThat(row.owes()).isTrue());
        marks.remove(ws, check, mark.getId(), author, "That test runs on a different branch.");
        page(root, token).jsonPath("$[0].response.resolution").isEqualTo("DISAGREE");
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
        http.get()
                .uri(detail)
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback")
                .isEmpty();
        page(root, token).jsonPath("$").isEmpty();
        card(root, token, finding.getId()).expectStatus().isNotFound();
        http.get()
                .uri(root + "/" + finding.getId() + "/response")
                .headers(h -> h.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    private WebTestClient.ResponseSpec card(String root, String token, UUID id) {
        return http.get()
                .uri(root + "/" + id + "/card")
                .headers(h -> h.setBearerAuth(token))
                .exchange();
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
