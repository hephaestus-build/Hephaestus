package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.EndedVersionAssignments;
import de.tum.cit.aet.hephaestus.practices.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewWriteGuard;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/** The write fence of an ended submitted version (ADR 0165): what a write holds, and what it ends. */
class SubmittedVersionFenceIntegrationTest extends AbstractResultAdmissionIntegrationTest {

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ReviewAdmissionData admissions;

    @Autowired
    private ReviewWriteGuard guard;

    @Autowired
    private EndedVersionAssignments assignments;

    @Autowired
    private ItemRepository items;

    @Autowired
    private JdbcClient jdbc;

    @Autowired
    private TransactionTemplate transactions;

    private Scenario course;
    private Scenario board;
    private long workspace;
    private long developer;
    private UUID team;
    private long teamItem;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        course = data.scenario();
        workspace = Objects.requireNonNull(course.workspace().getId());
        developer = Objects.requireNonNull(course.account().getId());
        team = UUID.randomUUID();
        jdbc.sql("INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (:id, :ws, 'Cups', now())")
                .param("id", team)
                .param("ws", workspace)
                .update();
        jdbc.sql("INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), :ws, :team, :account, now())")
                .param("ws", workspace)
                .param("team", team)
                .param("account", developer)
                .update();
        teamItem = jdbc.sql("INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
                        + " VALUES (:ws, :team, 'team.board', now()) RETURNING id")
                .param("ws", workspace)
                .param("team", team)
                .query(Long.class)
                .single();
        var item = new Item();
        item.setWorkspaceId(workspace);
        item.setKind(new ItemKind("team.board"));
        item.setSourceId(teamItem);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        board = new Scenario(course.workspace(), course.account(), course.practice(), item);
    }

    @Test
    void shouldLetAWriteGoOnOnlyWhileTheSubmittedVersionStands() {
        UUID standing = submitted(version(1)).review().getId();
        UUID withdrawnVersion = version(2);
        UUID withdrawn = submitted(withdrawnVersion).review().getId();
        UUID expiredVersion = version(3);
        UUID expired = submitted(expiredVersion).review().getId();
        UUID unnamed = submitted(UUID.randomUUID()).review().getId();
        // A writer defect: a team review of a team item that says it reads the revision of an item.
        UUID mislabelled = review(version(4), "ITEM_REVISION").review().getId();
        UUID otherWork =
                admissions.pending(course, Instant.now(), developer).review().getId();
        end(withdrawnVersion);
        jdbc.sql("UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = :id")
                .param("id", expiredVersion)
                .update();

        assertThat(ended(standing)).isFalse();
        assertThat(ended(otherWork)).isFalse();
        for (UUID refused : List.of(withdrawn, expired, unnamed, mislabelled))
            assertThat(ended(refused)).isTrue();

        // Removing the team item withdraws its versions.
        jdbc.sql("UPDATE team_item SET removed_at = now() WHERE id = :id")
                .param("id", teamItem)
                .update();
        assertThat(ended(standing)).isTrue();
    }

    @Test
    void shouldMakeAWithdrawalWaitForAWriteThatHoldsTheVersion() throws Exception {
        UUID version = version(1);
        UUID review = submitted(version).review().getId();
        var held = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var write = executor.submit(() -> transactions.executeWithoutResult(status -> {
                assertThat(guard.holdsEndedVersion(workspace, review)).isFalse();
                held.countDown();
                await(commit);
            }));
            try {
                assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
                var withdrawal = executor.submit(() -> end(version));
                assertThatThrownBy(() -> withdrawal.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                write.get(10, TimeUnit.SECONDS);
                withdrawal.get(10, TimeUnit.SECONDS);
            } finally {
                commit.countDown();
            }
        }

        assertThat(ended(review)).isTrue();
    }

    @Test
    void shouldMakeAWriteWaitForAnUncommittedWithdrawalAndSeeIt() throws Exception {
        UUID version = version(1);
        UUID review = submitted(version).review().getId();
        var withdrawn = new CountDownLatch(1);
        var commit = new CountDownLatch(1);

        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var withdrawal = executor.submit(() -> transactions.executeWithoutResult(status -> {
                end(version);
                withdrawn.countDown();
                await(commit);
            }));
            try {
                assertThat(withdrawn.await(10, TimeUnit.SECONDS)).isTrue();
                var write = executor.submit(() -> ended(review));
                assertThatThrownBy(() -> write.get(3, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
                commit.countDown();
                withdrawal.get(10, TimeUnit.SECONDS);
                assertThat(write.get(10, TimeUnit.SECONDS)).isTrue();
            } finally {
                commit.countDown();
            }
        }
    }

    @Test
    void shouldEndWhatTheAttemptHoldsOpenWithItsPracticeAndDropWhatItStaged() {
        var pending = submitted(version(1));
        UUID review = pending.review().getId();
        admissions.running(pending, 1);
        when(runtime.runtime(workspace, review))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        1,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        null,
                        "test-trace")))));
        jdbc.sql("UPDATE review_item SET state = 'STAGED', staged_attempt = 1, staged_payload ="
                        + " '{\"digest\":\"d\",\"candidate\":{\"summary\":\"a quote\"},\"evidence\":{}}'::jsonb"
                        + " WHERE review_id = :review")
                .param("review", review)
                .update();

        var withheld =
                transactions.execute(status -> assignments.withholdEndedVersion(workspace, review, pending.jobId(), 1));

        assertThat(withheld)
                .singleElement()
                .satisfies(item -> assertThat(item.reason()).isEqualTo("VERSION_UNAVAILABLE"));
        assertThat(count(
                        "review_item",
                        "state = 'WITHHELD' AND reason = 'VERSION_UNAVAILABLE'"
                                + " AND staged_payload IS NULL AND staged_attempt IS NULL",
                        review))
                .isOne();
        assertThat(count("review_practice", "status = 'WITHHELD' AND reason = 'VERSION_UNAVAILABLE'", review))
                .isOne();
    }

    private ReviewAdmissionData.Pending submitted(UUID version) {
        return review(version, "SUBMITTED_VERSION");
    }

    /** A running team review of the board that says it reads {@code version}. */
    private ReviewAdmissionData.Pending review(UUID version, String versionKind) {
        var pending = admissions.pending(board, Instant.now(), developer, version.toString());
        jdbc.sql("UPDATE review SET version_kind = :kind, audience = 'TEAM', audience_team_id = :team"
                        + " WHERE id = :id")
                .param("kind", versionKind)
                .param("team", team)
                .param("id", pending.review().getId())
                .update();
        return pending;
    }

    private UUID version(int number) {
        UUID version = UUID.randomUUID();
        jdbc.sql("INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at) VALUES (:id, :ws, :item, :number, :account,"
                        + " now() - interval '1 day', gen_random_uuid(), 'AVAILABLE', now() + interval '30 days')")
                .param("id", version)
                .param("ws", workspace)
                .param("item", teamItem)
                .param("number", number)
                .param("account", developer)
                .update();
        return version;
    }

    private void end(UUID version) {
        jdbc.sql("UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL WHERE id = :id")
                .param("id", version)
                .update();
    }

    private boolean ended(UUID review) {
        return Boolean.TRUE.equals(transactions.execute(status -> guard.holdsEndedVersion(workspace, review)));
    }

    private long count(String table, String condition, UUID review) {
        return jdbc.sql("SELECT count(*) FROM " + table + " WHERE " + condition + " AND review_id = :review")
                .param("review", review)
                .query(Long.class)
                .single();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(60, TimeUnit.SECONDS)) throw new IllegalStateException("The latch stayed closed");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
