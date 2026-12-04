package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.sql.Connection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class JdbcReplyCoverage implements ReplyCoverage {
    private final ReplyCoverageRepository rows;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    @Override
    public Cover cover(long workspaceId, String deliveryKey, List<Source> sources) {
        if (sources.size() > 10) throw new IllegalArgumentException("An answer covers at most 10 sources");
        var sorted =
                sources.stream().sorted(Comparator.comparing(Source::sourceKey)).toList();
        var session = Objects.requireNonNull(entityManager).unwrap(Session.class);
        // A native query can flush the caller's changes. Flush them before the batch savepoint.
        session.flush();
        var beforeCover = session.doReturningWork(Connection::setSavepoint);
        Map<String, String> conflicts = new LinkedHashMap<>();
        for (Source source : sorted) {
            String key = insertOrLock(workspaceId, deliveryKey, null, source);
            if (key != null && !deliveryKey.equals(key)) conflicts.put(source.sourceKey(), key);
        }
        session.doWork(connection -> {
            if (!conflicts.isEmpty()) connection.rollback(beforeCover);
            connection.releaseSavepoint(beforeCover);
        });
        return conflicts.isEmpty() ? new Covered() : new AlreadyAnswered(Map.copyOf(conflicts));
    }

    @Override
    public void markPosted(long workspaceId, String deliveryKey, String postTs) {
        rows.markPosted(workspaceId, deliveryKey, postTs);
    }

    @Override
    public boolean uncover(long workspaceId, String sourceKey, String deliveryKey) {
        return rows.uncover(workspaceId, sourceKey, deliveryKey) == 1;
    }

    @Override
    public Recovery recoverPosted(long workspaceId, String deliveryKey, String postTs, Source source) {
        String key = insertOrLock(workspaceId, deliveryKey, postTs, source);
        if (key == null) return Recovery.RESTORED;
        if (!deliveryKey.equals(key)) return Recovery.CONFLICT;
        rows.updatePost(workspaceId, source.sourceKey(), postTs);
        return Recovery.ALREADY;
    }

    /** Returns null on insert, or the key of the locked existing row. */
    private @Nullable String insertOrLock(
            long workspaceId, String deliveryKey, @Nullable String postTs, Source source) {
        while (true) {
            if (rows.insert(
                            workspaceId,
                            source.sourceKey(),
                            source.accountId(),
                            source.requestId(),
                            deliveryKey,
                            postTs)
                    == 1) return null;
            var key = rows.lockKey(workspaceId, source.sourceKey());
            if (key.isPresent()) return key.get();
            // An unposted row can be uncovered between the conflict and the locking read.
        }
    }
}
