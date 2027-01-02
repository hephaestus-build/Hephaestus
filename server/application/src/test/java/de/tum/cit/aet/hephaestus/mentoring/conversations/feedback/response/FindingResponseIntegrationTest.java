package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackExportRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.FeedbackErasure;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** A person answers a comment once, whatever it explains. The answer counts for the Findings that it can be about. */
@OwnerScope.StoredOwnerOperation
class FindingResponseIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.now().minus(1, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private FeedbackErasure erasure;

    @Autowired
    private FeedbackExportRepository exports;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixture;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long workspace;
    private long account;
    private UUID one;
    private UUID other;
    private String comment;

    /** One comment explains two Findings. */
    @BeforeEach
    void setUp() {
        var scenario = data.scenario();
        workspace = scenario.workspace().getId();
        account = Objects.requireNonNull(scenario.account().getId());
        var first = data.check(scenario, CheckOutcome.NOT_MET, AT);
        var second = data.check(data.onOtherPractice(scenario), CheckOutcome.NOT_MET, AT);
        one = data.commentAt(first, AT);
        other = data.commentAt(second, AT);
        comment = "comment:" + one;
        owner.update(
                "UPDATE feedback_delivery SET receipt=? WHERE workspace_id=? AND finding_version_id=?",
                comment,
                workspace,
                other);
        owner.update("UPDATE feedback_delivery SET finding_id=NULL WHERE workspace_id=?", workspace);
    }

    @Test
    void shouldCountOneAnswerToACommentForEachOfItsFindings() {
        var answer = answer(comment, null, "HELPFUL");

        assertThat(inWorkspace(() -> responses.findCurrent(workspace, List.of(one, other))))
                .hasSize(2)
                .allSatisfy(row -> {
                    assertThat(row.id()).isEqualTo(answer);
                    assertThat(row.usefulness()).isEqualTo("HELPFUL");
                })
                .extracting(CurrentResponse::target)
                .containsExactlyInAnyOrder(one, other);
        List<FeedbackExportRepository.Response> exported = Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            return exports.findResponses(account);
        }));
        assertThat(exported)
                .singleElement()
                .satisfies(row -> assertThat(row.getFindingIds()).containsExactlyInAnyOrder(one, other));
    }

    /** An edited comment stays the same comment, and the person has not seen its new Finding yet. */
    @Test
    void shouldNotCountForAFindingThatCameAfterTheAnswer() {
        var answer = UUID.randomUUID();
        owner.update("""
                INSERT INTO feedback_response(id,workspace_id,account_id,comment_key,usefulness,created_at)
                VALUES (?,?,?,?,'HELPFUL',?)
                """, answer, workspace, account, comment, Timestamp.from(AT.minusSeconds(1)));
        assertThat(current(one)).isEmpty();

        assertThat(erasure.workspacesWithExpiredRecords(AT.minusSeconds(2))).doesNotContain(workspace);
        assertThat(erasure.workspacesWithExpiredRecords(AT.minusSeconds(1))).contains(workspace);
        erasure.deleteExpiredRecords(workspace, AT.minusSeconds(1));
        assertThat(count(answer)).isZero();
    }

    @Test
    void shouldGoWithTheLastFindingOfTheComment() {
        var answer = answer(comment, null, "HELPFUL");
        // A new plan clears the Finding of the row, and the Finding stays.
        owner.update(
                "UPDATE feedback_delivery SET finding_version_id=NULL WHERE workspace_id=? AND finding_version_id=?",
                workspace,
                one);
        assertThat(count(answer)).isOne();
        delete(one);
        assertThat(count(answer)).isOne();
        assertThat(current(other)).isPresent();

        delete(other);
        assertThat(count(answer)).isZero();
    }

    @Test
    void shouldHaveExactlyOneTarget() {
        assertThatThrownBy(() -> answer(comment, one, "HELPFUL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_feedback_response_target");
        assertThatThrownBy(() -> answer(null, null, "HELPFUL"))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("ck_feedback_response_target");
    }

    private void delete(UUID version) {
        inWorkspace(() -> fixture.update(
                "DELETE FROM reviews.finding WHERE id=(SELECT finding_id FROM reviews.finding_version WHERE id=?)",
                version));
    }

    private UUID answer(@Nullable String key, @Nullable UUID finding, String usefulness) {
        var id = UUID.randomUUID();
        transactions.executeWithoutResult(_ -> {
            owners.keepWorkspaceJob(workspace);
            responses.append(id, workspace, account, null, key, finding, null, usefulness, null, false);
        });
        return id;
    }

    private Optional<CurrentResponse> current(UUID finding) {
        return inWorkspace(() -> responses.findCurrent(workspace, finding));
    }

    private <T> T inWorkspace(Supplier<T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(workspace);
            return read.get();
        }));
    }

    private long count(UUID answer) {
        return Objects.requireNonNull(
                owner.queryForObject("SELECT count(*) FROM feedback_response WHERE id=?", Long.class, answer));
    }
}
