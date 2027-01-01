package de.tum.cit.aet.hephaestus.actions.action.thread;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface ThreadMessageRows extends Repository<ThreadMessage, ThreadMessage.Key> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from ThreadMessage m where m.workspaceId = :workspaceId and m.id = :id")
    Optional<ThreadMessage> lock(long workspaceId, UUID id);

    Optional<ThreadMessage> findByWorkspaceIdAndId(long workspaceId, UUID id);

    @Query(value = """
        SELECT id FROM thread_message WHERE workspace_id=:workspaceId AND id=ANY(:ids) ORDER BY id FOR UPDATE
        """, nativeQuery = true)
    List<UUID> holdAll(long workspaceId, UUID[] ids);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "DELETE FROM thread_message WHERE workspace_id=:workspaceId AND id=ANY(:ids)", nativeQuery = true)
    int erase(long workspaceId, UUID[] ids);
}
