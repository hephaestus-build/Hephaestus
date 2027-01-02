package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.BoardAnswerRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ReviewResponseIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
    }

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Test
    void shouldNotExpandTheAnswersOfAnotherWorkspace(@Autowired WebTestClient http) {
        var foreign = data.answered(data.inAnotherWorkspace(scenario), Instant.now(), ReviewAudience.OPERATIONAL);
        http.get()
                .uri("/workspaces/" + scenario.workspace().getWorkspaceSlug() + "/practices/reviews/" + foreign.getId()
                        + "/answers")
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void shouldFilterOnlyByTheLatestSharedAnswer(
            @Autowired CheckCommunicationRepository communication,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var review = data.answered(scenario, Instant.now(), ReviewAudience.OPERATIONAL);
        long ws = review.getWorkspaceId();
        var ids = List.of(BoardAnswerRows.answerOf(review.getId()));
        var version = data.commentAt(review, Instant.now());
        for (boolean visible : List.of(true, false)) {
            jdbc.update("""
                INSERT INTO feedback_response(id, workspace_id, account_id, finding_version_id, resolution, admins_may_read, created_at)
                VALUES (?, ?, ?, ?, 'NOT_APPLICABLE', ?, clock_timestamp())
                """, UUID.randomUUID(), ws, scenario.account().getId(), version, visible);
            transactions.executeWithoutResult(status -> {
                owners.keepWorkspaceJob(ws);
                var page = PageRequest.ofSize(10);
                assertThat(communication.matchingAnswers(ws, ids, "HELPFUL", page))
                        .isEmpty();
                for (String signal : List.of("ANSWERED", "NOT_APPLICABLE")) {
                    var answers = communication.matchingAnswers(ws, ids, signal, page);
                    if (visible) {
                        assertThat(answers).singleElement().satisfies(answer -> {
                            assertThat(answer.getCheckId()).isEqualTo(ids.getFirst());
                            assertThat(answer.getFindingVersionId()).isEqualTo(version);
                        });
                    } else {
                        assertThat(answers).isEmpty();
                    }
                }
            });
        }
    }

    @Test
    void shouldFindADisagreementWhileItsDisputeIsOpen(
            @Autowired CheckCommunicationRepository communication,
            @Autowired OwnerScope owners,
            @Autowired TransactionTemplate transactions) {
        var review = data.answered(scenario, Instant.now(), ReviewAudience.OPERATIONAL);
        long ws = review.getWorkspaceId();
        long told = Objects.requireNonNull(scenario.account().getId());
        long colleague = Objects.requireNonNull(data.member(ws).getId());
        var version = data.commentAt(review, Instant.now());
        Function<String, List<UUID>> found = signal -> Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(ws);
            return communication
                    .matchingAnswers(
                            ws, List.of(BoardAnswerRows.answerOf(review.getId())), signal, PageRequest.ofSize(10))
                    .stream()
                    .map(CheckCommunicationRepository.Answer::getFindingVersionId)
                    .toList();
        }));
        // The feedback tells one person, so a dispute of somebody else is no answer to it.
        dispute(ws, version, colleague);
        assertThat(found.apply("DISPUTED")).isEmpty();

        dispute(ws, version, told);
        assertThat(found.apply("DISPUTED")).containsExactly(version);
        assertThat(found.apply("ANSWERED")).containsExactly(version);
        assertThat(found.apply("ADDRESSED")).isEmpty();

        jdbc.update("""
                UPDATE reviews.dispute SET decision='STANDS', decision_reason='It is not.', decided_at=clock_timestamp()
                WHERE workspace_id=? AND created_by_id=?
                """, ws, told);
        assertThat(found.apply("DISPUTED")).isEmpty();
    }

    private void dispute(long ws, UUID version, long person) {
        jdbc.update("""
                INSERT INTO reviews.dispute(id,workspace_id,finding_version_id,about,reason,created_by_id,created_at)
                VALUES (gen_random_uuid(),?,?,'CLAIM','It is tested elsewhere.',?,clock_timestamp())
                """, ws, version, person);
    }
}
