package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JdbcReplyCoverage implements ReplyCoverage {
    private final JdbcTemplate jdbc;

    @Override
    public Cover cover(long workspaceId, String deliveryKey, List<Source> sources) {
        if (sources.size() > 10) throw new IllegalArgumentException("An answer covers at most 10 sources");
        var sorted =
                sources.stream().sorted(Comparator.comparing(Source::sourceKey)).toList();
        return Objects.requireNonNull(jdbc.execute((ConnectionCallback<Cover>) connection -> {
            // A conflict rolls back this batch without rolling back the caller's work.
            var beforeCover = connection.setSavepoint();
            Map<String, String> conflicts = new LinkedHashMap<>();
            for (Source source : sorted) {
                String key = insertOrLock(workspaceId, deliveryKey, null, source);
                if (key != null && !deliveryKey.equals(key)) conflicts.put(source.sourceKey(), key);
            }
            if (!conflicts.isEmpty()) connection.rollback(beforeCover);
            connection.releaseSavepoint(beforeCover);
            return conflicts.isEmpty() ? new Covered() : new AlreadyAnswered(Map.copyOf(conflicts));
        }));
    }

    @Override
    public void markPosted(long workspaceId, String deliveryKey, String postTs) {
        jdbc.update("""
            WITH locked AS MATERIALIZED (
                SELECT source_key FROM reply_coverage
                WHERE workspace_id = ? AND delivery_key = ?
                ORDER BY source_key COLLATE "C" FOR UPDATE
            )
            UPDATE reply_coverage c SET post_ts = ? FROM locked
            WHERE c.workspace_id = ? AND c.source_key = locked.source_key
            """, workspaceId, deliveryKey, postTs, workspaceId);
    }

    @Override
    public boolean uncover(long workspaceId, String sourceKey, String deliveryKey) {
        return jdbc.update("""
            DELETE FROM reply_coverage
            WHERE workspace_id = ? AND source_key = ? AND delivery_key = ? AND post_ts IS NULL
            """, workspaceId, sourceKey, deliveryKey) == 1;
    }

    @Override
    public Recovery recoverPosted(long workspaceId, String deliveryKey, String postTs, Source source) {
        String key = insertOrLock(workspaceId, deliveryKey, postTs, source);
        if (key == null) return Recovery.RESTORED;
        if (!deliveryKey.equals(key)) return Recovery.CONFLICT;
        jdbc.update("""
            UPDATE reply_coverage SET post_ts = ? WHERE workspace_id = ? AND source_key = ?
            """, postTs, workspaceId, source.sourceKey());
        return Recovery.ALREADY;
    }

    /** Returns null on insert, or the key of the locked existing row. */
    private @Nullable String insertOrLock(
            long workspaceId, String deliveryKey, @Nullable String postTs, Source source) {
        while (true) {
            if (jdbc.update(
                            """
                            INSERT INTO reply_coverage (workspace_id, source_key, account_id, request_id, delivery_key, post_ts)
                            VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (workspace_id, source_key) DO NOTHING
                            """,
                            workspaceId,
                            source.sourceKey(),
                            source.accountId(),
                            source.requestId(),
                            deliveryKey,
                            postTs)
                    == 1) return null;
            var keys = jdbc.queryForList("""
                SELECT delivery_key FROM reply_coverage
                WHERE workspace_id = ? AND source_key = ? FOR UPDATE
                """, String.class, workspaceId, source.sourceKey());
            if (!keys.isEmpty()) return keys.getFirst();
            // An unposted row can be uncovered between the conflict and the locking read.
        }
    }
}
