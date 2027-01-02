package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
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
        checks = fixtureSql.asWorkspaceCaller(checks);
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
    CheckRepository checks;

    @Autowired
    ConversationContextLocks context;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Test
    void developerSelectionRetainsOtherWorkKinds() {
        var r = data.check(scenario, CheckOutcome.MET, Instant.now());
        assertThat(underTheFence(
                        r.getWorkspaceId(),
                        () -> erasure.eraseConversationFeedbackAboutUser(r.getWorkspaceId(), scenarioAccountId, null)))
                .isZero();
        assertThat(checks.findById(r.getId())).isPresent();
    }

    /** A caller that took no context fence is refused before it locks a practices row. */
    @Test
    void shouldRefuseAWithdrawalWhoseCallerHoldsNoContextFence() {
        var r = data.check(scenario, CheckOutcome.NOT_MET, Instant.now());

        assertThatThrownBy(
                        () -> erasure.eraseConversationFeedbackAboutUser(r.getWorkspaceId(), scenarioAccountId, null))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    // A shared hold, as a turn's handoff takes it, is not enough.
                    assertThat(jdbc.queryForObject(
                                    "SELECT pg_try_advisory_xact_lock_shared(hashtextextended(?, 0))",
                                    Boolean.class,
                                    "conversation-context:" + r.getWorkspaceId()))
                            .isTrue();
                    erasure.eraseConversationFeedbackAboutUser(r.getWorkspaceId(), scenarioAccountId, null);
                }))
                .isInstanceOf(IllegalStateException.class);
        assertThat(checks.findById(r.getId())).isPresent();
    }

    /** Runs the erasure as its production callers do: in their transaction, after they take the context fence. */
    private Integer underTheFence(long workspaceId, Supplier<Integer> erasure) {
        return Objects.requireNonNull(transactions.execute(status -> {
            context.exclude(List.of(workspaceId));
            return WorkFixtures.inWorkspace(workspaceId, erasure);
        }));
    }
}
