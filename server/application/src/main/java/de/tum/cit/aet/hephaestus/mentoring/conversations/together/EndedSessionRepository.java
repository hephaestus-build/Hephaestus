package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.List;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface EndedSessionRepository extends Repository<EndedSession, EndedSession.Id> {
    @Transactional
    EndedSession save(EndedSession ended);

    @Query("""
            SELECT e.id.session FROM EndedSession e WHERE e.workspaceId = :workspaceId AND e.id.itemId = :itemId
            """)
    List<String> of(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);
}
