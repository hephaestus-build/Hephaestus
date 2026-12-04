package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage.Source;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.transaction.BeforeTransaction;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class ReplyCoverageIntegrationTest extends BaseIntegrationTest {
    private static final String KEY = "slack:v1:" + "1".repeat(40);
    private static final String OTHER = "slack:v1:" + "2".repeat(40);
    private static final String TS = "1700000000.000010";
    private static final long ACCOUNT = 8649995L;

    @Autowired
    private ReplyCoverage coverage;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private OwnerScope owners;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long workspace;

    @BeforeTransaction
    void setUp() {
        workspace = Objects.requireNonNull(workspaces
                .saveAndFlush(WorkspaceTestFixtures.activeWorkspace("reply-coverage-" + UUID.randomUUID()))
                .getId());
    }

    @Test
    void shouldCoverEachSourceAndAllowASameKeyRetry() {
        var a = source("000001");
        var b = source("000002");
        assertThat(coverage.cover(workspace, KEY, List.of(b, a))).isEqualTo(new ReplyCoverage.Covered());
        coverage.markPosted(workspace, KEY, TS);
        assertThat(coverage.cover(workspace, KEY, List.of(a, b))).isEqualTo(new ReplyCoverage.Covered());
        assertThat(rows(a, b))
                .allSatisfy(row ->
                        assertThat(row).containsEntry("delivery_key", KEY).containsEntry("post_ts", TS))
                .hasSize(2);
    }

    @Test
    void shouldReturnAllConflictsWithoutKeepingAFreeSource() {
        var free = source("000001");
        var first = source("000002");
        var second = source("000003");
        coverage.cover(workspace, OTHER, List.of(first, second));
        String displayName = "Renamed before the coverage attempt";
        workspaces.findById(workspace).orElseThrow().setDisplayName(displayName);

        assertThat(coverage.cover(workspace, KEY, List.of(second, free, first)))
                .isEqualTo(
                        new ReplyCoverage.AlreadyAnswered(Map.of(first.sourceKey(), OTHER, second.sourceKey(), OTHER)));
        assertThat(rows(free, free)).isEmpty();
        assertThat(rows(first, second)).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT display_name FROM workspace WHERE id = ?", String.class, workspace))
                .isEqualTo(displayName);
    }

    @Test
    void shouldRecordThePostOnlyOnRowsOfThatDeliveryKey() {
        var answered = source("000001");
        var other = source("000002");
        coverage.cover(workspace, KEY, List.of(answered));
        coverage.cover(workspace, OTHER, List.of(other));
        coverage.markPosted(workspace, KEY, TS);

        assertThat(rows(answered, other)).extracting(row -> row.get("post_ts")).containsExactly(TS, null);
    }

    @Test
    void shouldLeaveCoverageInAnotherWorkspaceUntouched() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        coverage.markPosted(workspace + 1, KEY, TS);
        assertThat(coverage.uncover(workspace + 1, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("post_ts", null));
    }

    @Test
    void shouldUncoverAnUnpostedSourceOfTheSameKey() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isTrue();
        assertThat(rows(source, source)).isEmpty();
    }

    @Test
    void shouldKeepAPostedSource() {
        var source = source("000001");
        coverage.recoverPosted(workspace, KEY, TS, source);
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source)).hasSize(1);
    }

    @Test
    void shouldKeepASourceOfAnotherKey() {
        var source = source("000001");
        coverage.cover(workspace, OTHER, List.of(source));
        assertThat(coverage.uncover(workspace, source.sourceKey(), KEY)).isFalse();
        assertThat(rows(source, source)).hasSize(1);
    }

    @Test
    void shouldRestoreThePostedRowForAnUncoveredSource() {
        var source = source("000001");
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.RESTORED);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row ->
                        assertThat(row).containsEntry("delivery_key", KEY).containsEntry("post_ts", TS));
    }

    @Test
    void shouldSetThePostOnASourceAlreadyCoveredByTheKey() {
        var source = source("000001");
        coverage.cover(workspace, KEY, List.of(source));
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.ALREADY);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("post_ts", TS));
    }

    @Test
    void shouldKeepTheOtherKeyOnARecoveryConflict() {
        var source = source("000001");
        coverage.cover(workspace, OTHER, List.of(source));
        assertThat(coverage.recoverPosted(workspace, KEY, TS, source)).isEqualTo(ReplyCoverage.Recovery.CONFLICT);
        assertThat(rows(source, source))
                .singleElement()
                .satisfies(row ->
                        assertThat(row).containsEntry("delivery_key", OTHER).containsEntry("post_ts", null));
    }

    @Test
    void shouldDeleteCoverageWithTheMentorRequest() {
        var source = source("000001");
        coverage.recoverPosted(workspace, KEY, TS, source);
        // The coverage row and the cascade must run in the same transaction.
        owners.ofJob(source.accountId());
        assertThat(jdbc.update(
                        "DELETE FROM mentor_request WHERE account_id = ? AND id = ?",
                        source.accountId(),
                        source.requestId()))
                .isOne();
        assertThat(rows(source, source)).isEmpty();
    }

    private List<Map<String, @Nullable Object>> rows(Source first, Source last) {
        return jdbc.queryForList("""
            SELECT delivery_key, post_ts FROM reply_coverage
            WHERE workspace_id = ? AND source_key IN (?, ?) ORDER BY source_key
            """, workspace, first.sourceKey(), last.sourceKey());
    }

    private Source source(String micros) {
        var request = UUID.randomUUID();
        var source = UUID.randomUUID();
        String ts = "1700000000." + micros;
        owner.update("""
            INSERT INTO mentor_source(id, account_id, binding_id, workspace_id, container_id, native_message_id,
                producer, revision, state)
            VALUES (?, ?, 7, ?, 'D1', ?, 'MENTOR', ?, 'LIVE')
            """, source, ACCOUNT, workspace, source.toString(), ts);
        owner.update("""
            INSERT INTO mentor_request(id, account_id, source_id, version, state, audience_transport,
                audience_connection_id, audience_container_id, scope_account_generation, scope_reader_epoch,
                scope_consent_epoch, scope_authority, opened_at, deadline, admitted_revision, admitted_source_ref,
                delivery_generation)
            VALUES (?, ?, ?, 1, 'OPEN', 'SLACK', 7, 'D1', 1, 1, 1, 'PERSONAL', now(), now(), ?, 'event', 0)
            """, request, ACCOUNT, source, ts);
        return new Source("slack:T1:D1:" + ts, ACCOUNT, request);
    }
}
