package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The SQL of the mentor's answers, under the owner that the commit binds. */
@WorkspaceAgnostic("An answer belongs to its account; row-level security scopes it, and its place's purge erases it")
interface MentorAnswerRepository extends Repository<MentorMessage, UUID> {
    /**
     * The request's answer, numbered {@code seq} in its place. It has no parent: only a question has one. A second
     * answer to the request breaks {@code uk_mentor_message_request} and fails the commit.
     */
    @Modifying
    @Query(value = """
            INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, seq, text, created_at)
            VALUES (:id, :account, :place, 'ANSWER', CAST(:id AS varchar), :request, :seq, :text, clock_timestamp())
            """, nativeQuery = true)
    int insert(
            @Param("id") UUID id,
            @Param("account") long account,
            @Param("place") UUID place,
            @Param("request") UUID request,
            @Param("seq") long seq,
            @Param("text") String text);
}
