package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface SendPassRepository extends Repository<SendPass, SendPass.Id> {
    @Transactional
    SendPass save(SendPass pass);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("""
            DELETE FROM SendPass p
            WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId AND p.id.sender = :sender
            """)
    void used(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("sender") String sender);

    @Query("""
            SELECT p FROM SendPass p
            WHERE p.workspaceId = :workspaceId AND p.id.itemId = :itemId AND p.id.sender = :sender
            """)
    Optional<SendPass> find(
            @Param("workspaceId") long workspaceId, @Param("itemId") long itemId, @Param("sender") String sender);
}
