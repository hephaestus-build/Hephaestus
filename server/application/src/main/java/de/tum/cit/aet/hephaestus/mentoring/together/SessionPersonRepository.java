package de.tum.cit.aet.hephaestus.mentoring.together;

import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

interface SessionPersonRepository extends Repository<SessionPerson, SessionPerson.Id> {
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

    /** The rows that name the removed message as the source of a text. */
    @Modifying
    @NativeQuery("DELETE FROM text_source WHERE workspace_id = :workspaceId AND entry_id = :messageId")
    int forget(@Param("workspaceId") long workspaceId, @Param("messageId") UUID messageId);

    @Modifying
    @Query("DELETE FROM SessionPerson x WHERE x.id.workspaceId = :workspaceId")
    void deleteOf(@Param("workspaceId") long workspaceId);
}
