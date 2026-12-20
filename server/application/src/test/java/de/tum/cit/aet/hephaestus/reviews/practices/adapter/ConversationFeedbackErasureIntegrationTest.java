package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class ConversationFeedbackErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    ConversationFeedbackErasureAdapter erasure;

    @Autowired
    ResultRepository results;

    @Autowired
    ConversationContextLocks context;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void emptyThreadSelectionDeletesNothing() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        assertThat(erasure.eraseForThreads(r.getWorkspaceId(), List.of())).isZero();
        assertThat(results.findById(r.getId())).isPresent();
    }

    @Test
    void conversationErasureDoesNotEraseScmResults() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        long ws = r.getWorkspaceId();
        assertThat(underTheFence(ws, () -> erasure.eraseAllConversationForWorkspace(ws)))
                .isZero();
        assertThat(results.findById(r.getId())).isPresent();
    }

    @Test
    void developerSelectionRetainsOtherWorkKinds() {
        var r = data.result(scenario, ResultOutcome.MET, Instant.now());
        assertThat(underTheFence(
                        r.getWorkspaceId(),
                        () -> erasure.eraseConversationFeedbackAboutUser(r.getWorkspaceId(), scenarioAccountId)))
                .isZero();
        assertThat(results.findById(r.getId())).isPresent();
    }

    /** A caller that took no context fence is refused before it locks a practices row. */
    @Test
    void shouldRefuseAWithdrawalWhoseCallerHoldsNoContextFence() {
        var r = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());

        assertThatThrownBy(() -> erasure.eraseAllConversationForWorkspace(r.getWorkspaceId()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    // A shared hold, as a turn's handoff takes it, is not enough.
                    assertThat(jdbc.queryForObject(
                                    "SELECT pg_try_advisory_xact_lock_shared(hashtextextended(?, 0))",
                                    Boolean.class,
                                    "conversation-context:" + r.getWorkspaceId()))
                            .isTrue();
                    erasure.eraseAllConversationForWorkspace(r.getWorkspaceId());
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(results.findById(r.getId())).isPresent();
    }

    /** Runs the erasure as its production callers do: in their transaction, after they take the context fence. */
    private Integer underTheFence(long workspaceId, Supplier<Integer> erasure) {
        return Objects.requireNonNull(transactions.execute(status -> {
            context.exclude(List.of(workspaceId));
            return erasure.get();
        }));
    }
}
