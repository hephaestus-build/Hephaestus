package de.tum.cit.aet.hephaestus.context.connections.notices;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemAction;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemQuery.Report;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface NoticeRepository extends Repository<Notice, Notice.Key> {
    record Row(
            long connectionId,
            String tool,
            ConnectionProblemType cause,
            ConnectionProblemAction action,
            long revision,
            Instant openedAt,
            @Nullable Instant closedAt) {
        Report repairKey() {
            return new Report(cause, action, revision, openedAt).repairKey();
        }
    }

    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.context.connections.notices.NoticeRepository$Row(
            n.connectionId, n.tool, n.cause, n.action, n.revision, n.openedAt, n.closedAt)
        FROM Notice n WHERE n.workspaceId = :workspaceId
        ORDER BY n.closedAt DESC NULLS FIRST, n.openedAt DESC, n.tool, n.cause
        """)
    List<Row> list(long workspaceId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT n FROM Notice n WHERE n.workspaceId = :workspaceId ORDER BY n.tool, n.cause")
    List<Notice> hold(long workspaceId);

    // Two listeners can hold the same source rows for share and see the same missing notice.
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
        INSERT INTO notice (workspace_id, tool, cause, action, connection_id, revision, opened_at)
        VALUES (:workspaceId, :tool, :#{#report.type().name()}, :#{#report.action().name()},
                :connectionId, :#{#report.revision()}, :openedAt)
        ON CONFLICT (workspace_id, tool, cause) DO NOTHING
        """)
    void open(long workspaceId, String tool, long connectionId, Report report, Instant openedAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM Notice n WHERE n.workspaceId = :workspaceId AND n.connectionId = :connectionId")
    void forget(long workspaceId, long connectionId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM Notice n WHERE n.workspaceId = :workspaceId")
    void purge(long workspaceId);
}
