package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.reviews.evidence.model.Evidence;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The people whom the evidence of a Finding names, for {@link StoredFindingWriters}. It reads no words. */
@Transactional(readOnly = true)
interface FindingWriterRepository extends Repository<Evidence, UUID> {
    interface Copied {
        long getServerId();

        String getSubject();

        @Nullable
        String getTeamId();
    }

    @NativeQuery("""
            SELECT DISTINCT unnest(e.writer_keys) FROM finding f
            JOIN evidence e ON e.workspace_id=f.workspace_id AND e.check_id=f.check_id
            WHERE f.workspace_id=:workspaceId AND f.id=ANY(:findings)
            """)
    Set<String> writerKeys(@Param("workspaceId") long workspaceId, @Param("findings") UUID[] findings);

    @NativeQuery("""
            SELECT DISTINCT unnest(e.writer_account_ids) FROM finding f
            JOIN evidence e ON e.workspace_id=f.workspace_id AND e.check_id=f.check_id
            WHERE f.workspace_id=:workspaceId AND f.id=ANY(:findings)
            """)
    Set<Long> writerAccounts(@Param("workspaceId") long workspaceId, @Param("findings") UUID[] findings);

    @NativeQuery("""
            SELECT DISTINCT i.server_id AS serverId,i.subject AS subject,i.team_id AS teamId FROM finding f
            JOIN review_check c ON c.workspace_id=f.workspace_id AND c.id=f.check_id
            JOIN review_item_copied_identity i ON i.workspace_id=c.workspace_id AND i.review_id=c.review_id
              AND i.practice_id=c.practice_id AND i.item_id=c.item_id
            WHERE f.workspace_id=:workspaceId AND f.id=ANY(:findings) AND NOT i.only_named
            """)
    List<Copied> copied(@Param("workspaceId") long workspaceId, @Param("findings") UUID[] findings);
}
