package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface SendPassRepository extends Repository<SendPass, SendPass.Id> {
    SendPass save(SendPass pass);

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
