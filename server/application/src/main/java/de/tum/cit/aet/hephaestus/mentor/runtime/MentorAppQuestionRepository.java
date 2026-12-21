package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The SQL of the questions that a person asks outside a workspace. Row-level security limits every statement to the
 * bound account's rows, and each one names the account too.
 */
@WorkspaceAgnostic("A question outside a workspace belongs to its account; row-level security scopes it")
public interface MentorAppQuestionRepository extends Repository<MentorMessage, UUID> {
    /** The question that an earlier ask stored under a client event id; without its words once it was deleted. */
    record Asked(
            String sourceState,
            UUID requestId,
            String requestState,
            @Nullable UUID questionId,
            @Nullable String text) {}

    /** A question to store: its client event id, its request and its number in the place. */
    record NewQuestion(
            UUID id, long account, UUID place, String event, UUID request, long seq, String text, Instant askedAt) {
        @Override
        public String toString() {
            return "NewQuestion[id=" + id + "]";
        }
    }

    /** A question's request and source, which a delete fences and marks deleted. */
    record Withdrawn(UUID requestId, UUID sourceId) {}

    @Query(value = """
            SELECT s.state AS sourceState, r.id AS requestId, r.state AS requestState, m.id AS questionId, m.text AS text
            FROM mentor_source s
            JOIN mentor_request r ON r.account_id = s.account_id AND r.owner_kind = 'PERSONAL' AND r.source_id = s.id
            LEFT JOIN mentor_message m ON m.account_id = s.account_id AND m.request_id = r.id AND m.kind = 'QUESTION'
            WHERE s.account_id = :account AND s.owner_kind = 'PERSONAL' AND s.transport = 'APP'
                AND s.native_message_id = :event
            """, nativeQuery = true)
    Optional<Asked> asked(@Param("account") long account, @Param("event") String clientEventId);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_message(id, account_id, place_id, owner_kind, kind, native_id, request_id, seq, text,
                created_at)
            VALUES (:#{#q.id()}, :#{#q.account()}, :#{#q.place()}, 'PERSONAL', 'QUESTION', :#{#q.event()},
                :#{#q.request()}, :#{#q.seq()}, :#{#q.text()}, :#{#q.askedAt()})
            """, nativeQuery = true)
    int insertQuestion(@Param("q") NewQuestion question);

    /** The person's questions outside a workspace that can still be answered at {@code now}. */
    @Query(value = """
            SELECT count(*) FROM mentor_request
            WHERE account_id = :account AND owner_kind = 'PERSONAL' AND kind = 'MESSAGE' AND audience_transport = 'APP'
                AND scope_workspace_id IS NULL AND state IN ('OPEN', 'RUNNING') AND deadline > :now
            """, nativeQuery = true)
    long waiting(@Param("account") long account, @Param("now") Instant now);

    /**
     * The questions of the person's own place with their sources, in source order, which is the order that a delete
     * locks them.
     *
     * @param question the one question to take, or {@code null} for all of them
     */
    @Query(value = """
            SELECT r.id AS requestId, r.source_id AS sourceId
            FROM mentor_message m
            JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id AND p.kind = 'APP'
                AND p.workspace_id IS NULL
            JOIN mentor_request r ON r.account_id = m.account_id AND r.owner_kind = 'PERSONAL' AND r.id = m.request_id
            WHERE m.account_id = :account AND m.kind = 'QUESTION'
                AND (CAST(:question AS uuid) IS NULL OR m.id = CAST(:question AS uuid))
            ORDER BY r.source_id
            """, nativeQuery = true)
    List<Withdrawn> questions(@Param("account") long account, @Param("question") @Nullable UUID question);

    /** The sources of the listed requests that a restore brought back, whichever of them the account still has. */
    @Query(value = """
            SELECT r.id AS requestId, r.source_id AS sourceId FROM mentor_request r
            JOIN mentor_source s ON s.account_id = r.account_id AND s.id = r.source_id
            WHERE r.account_id = :account AND r.owner_kind = 'PERSONAL' AND s.owner_kind = 'PERSONAL'
                AND r.id IN (:requests)
                AND (s.state <> 'DELETED' OR EXISTS (
                    SELECT 1 FROM mentor_message m WHERE m.account_id = r.account_id AND m.request_id = r.id))
            ORDER BY r.source_id
            """, nativeQuery = true)
    List<Withdrawn> restored(@Param("account") long account, @Param("requests") Collection<UUID> requests);

    /** One message of the person's own conversation, as a later question reads it. */
    record Message(UUID id, UUID requestId, String kind, String text, Instant createdAt) {
        ContextPacket.Role role() {
            return MentorMessage.Kind.valueOf(kind) == MentorMessage.Kind.QUESTION
                    ? ContextPacket.Role.PERSON
                    : ContextPacket.Role.MENTOR;
        }

        @Override
        public String toString() {
            return "Message[id=" + id + ", kind=" + kind + "]";
        }
    }

    /**
     * The request's question and, after it, at most {@code earlier} messages before it, newest first. An answer counts as
     * old as its question, so the answer to an earlier question is read even when it came after this one was asked. An
     * answer whose attempt read another goal than {@code attempt} did is left out: the person forgot that goal.
     */
    @Query(value = """
            SELECT m.id AS id, m.request_id AS requestId, m.kind AS kind, m.text AS text, m.created_at AS createdAt
            FROM mentor_message q
            JOIN mentor_message m ON m.account_id = q.account_id AND m.place_id = q.place_id
            LEFT JOIN mentor_message asked ON m.kind = 'ANSWER' AND asked.account_id = m.account_id
                AND asked.request_id = m.request_id AND asked.kind = 'QUESTION'
            WHERE q.account_id = :account AND q.request_id = :request AND q.kind = 'QUESTION'
                AND COALESCE(asked.seq, m.seq) <= q.seq
                AND (m.kind = 'QUESTION' OR NOT EXISTS (
                    SELECT 1 FROM mentor_attempt a
                    JOIN mentor_attempt_basis_edge e ON e.account_id = a.account_id AND e.owner_kind = a.owner_kind
                        AND e.attempt_id = a.id AND e.kind = 'GOAL'
                    WHERE a.account_id = m.account_id AND a.owner_kind = 'PERSONAL' AND a.request_id = m.request_id
                        AND NOT EXISTS (
                            SELECT 1 FROM mentor_attempt_basis_edge own
                            WHERE own.account_id = a.account_id AND own.owner_kind = 'PERSONAL'
                                AND own.attempt_id = :attempt AND own.kind = 'GOAL' AND own.ref_id = e.ref_id)))
            ORDER BY COALESCE(asked.seq, m.seq) DESC, m.seq DESC
            LIMIT :earlier + 1
            """, nativeQuery = true)
    List<Message> read(
            @Param("account") long account,
            @Param("request") UUID request,
            @Param("attempt") UUID attempt,
            @Param("earlier") int earlier);

    /**
     * A message of any of the person's places, as their own export holds it, with the transport of the question that
     * it asks or answers. No workspace for their own place.
     */
    record Exported(
            @Nullable Long workspaceId, UUID placeId, String transport, String kind, String text, Instant createdAt) {
        @Override
        public String toString() {
            return "Exported[placeId=" + placeId + ", kind=" + kind + "]";
        }
    }

    /** The person's messages in every place, each place's in their order. */
    @Query(value = """
            SELECT p.workspace_id AS workspaceId, p.id AS placeId, s.transport AS transport, m.kind AS kind,
                m.text AS text, m.created_at AS createdAt
            FROM mentor_message m
            JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id
            JOIN mentor_request r ON r.account_id = m.account_id AND r.owner_kind = 'PERSONAL' AND r.id = m.request_id
            JOIN mentor_source s ON s.account_id = r.account_id AND s.owner_kind = 'PERSONAL' AND s.id = r.source_id
            WHERE m.account_id = :account
            ORDER BY p.created_at, p.id, m.seq
            """, nativeQuery = true)
    List<Exported> exported(@Param("account") long account);

    /** How many of the messages the account still has. */
    @Query(
            value = "SELECT count(*) FROM mentor_message WHERE account_id = :account AND id IN (:messages)",
            nativeQuery = true)
    long existing(@Param("account") long account, @Param("messages") Collection<UUID> messages);

    /**
     * Deletes each question with its answer, and each later answer that rests on a message deleted here: it can repeat
     * the words. The basis of the attempts names what each answer read. Later questions stay.
     */
    @Modifying
    @Query(value = """
            WITH RECURSIVE gone(id) AS (
                SELECT m.id FROM mentor_message m WHERE m.account_id = :account AND m.request_id IN (:requests)
                UNION
                SELECT answer.id FROM gone
                JOIN mentor_attempt_basis_edge e ON e.account_id = :account AND e.owner_kind = 'PERSONAL'
                    AND e.kind = 'MESSAGE' AND e.ref_id = CAST(gone.id AS text)
                JOIN mentor_attempt a ON a.account_id = :account AND a.owner_kind = 'PERSONAL' AND a.id = e.attempt_id
                JOIN mentor_message answer ON answer.account_id = :account AND answer.request_id = a.request_id
                    AND answer.kind = 'ANSWER')
            DELETE FROM mentor_message m USING gone WHERE m.account_id = :account AND m.id = gone.id
            """, nativeQuery = true)
    int deleteMessages(@Param("account") long account, @Param("requests") Collection<UUID> requests);
}
