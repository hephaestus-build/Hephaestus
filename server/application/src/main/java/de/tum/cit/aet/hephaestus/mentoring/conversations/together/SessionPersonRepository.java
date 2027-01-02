package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface SessionPersonRepository extends Repository<SessionPerson, SessionPerson.Id> {
    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO session_person(workspace_id, session, subject)
            SELECT :workspaceId, :session, subject FROM unnest(CAST(:subjects AS text[])) subject
            ON CONFLICT DO NOTHING
            """)
    void add(
            @Param("workspaceId") long workspaceId,
            @Param("session") String session,
            @Param("subjects") String[] subjects);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query("DELETE FROM SessionPerson x WHERE x.id.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
