package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.evaluation.cases.CalibrationSessions;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface CalibrationSessionRepository extends Repository<WorkflowConversation, UUID>, CalibrationSessions {
    /** The workflow conversations of the owner, in ID order. Those of no case are in the list only if asked. */
    @Override
    @NativeQuery("""
            SELECT id FROM workflow_conversation
            WHERE workspace_id=:workspaceId AND account_id=:accountId
              AND (CAST(:includeUnbound AS boolean) OR case_id IS NOT NULL)
            ORDER BY id
            """)
    List<UUID> findConversationIds(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("includeUnbound") boolean includeUnbound);

    @Override
    @NativeQuery("""
            SELECT id FROM workflow_conversation
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND case_id=:captureId
            ORDER BY id
            """)
    List<UUID> findConversationIdsOfCase(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @Override
    @NativeQuery("""
            SELECT EXISTS(SELECT 1 FROM workflow_conversation
              WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id)
            """)
    boolean existsSession(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);
}
