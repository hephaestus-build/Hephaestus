package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Personal app rows under the caller's bound account and the store's row-level policies. */
@WorkspaceAgnostic("The account sees its own app places and those kept after a workspace purge")
interface MentorPersonalConversationRepository extends Repository<MentorMessage, UUID> {

    String PLACE = "p.account_id = :account AND p.kind = 'APP' AND p.id = ANY(CAST(:placeIds AS uuid[]))";

    String TURN_COLUMNS = """
            r.id AS "turnId", p.id AS "placeId", q.native_id AS "clientEventId", r.state AS "requestState",
            r.end_reason AS "endReason", r.opened_at AS "openedAt", r.settled_at AS "settledAt",
            COALESCE(a.claims, 0) AS claims,
            COALESCE(a.state = 'LEASED' AND a.leased_until > statement_timestamp()
                AND a.deadline > statement_timestamp() AND r.deadline > statement_timestamp(), false) AS running
            """;

    String TURNS = """
            FROM mentor_place p
            JOIN mentor_message q ON q.account_id = p.account_id AND q.place_id = p.id AND q.kind = 'QUESTION'
            JOIN mentor_request r ON r.account_id = q.account_id AND r.id = q.request_id
                AND r.owner_kind = 'PERSONAL' AND r.kind = 'MESSAGE' AND r.audience_transport = 'APP'
                AND r.audience_container_id = p.id::text
                AND ((p.workspace_id IS NULL AND r.scope_authority = 'PERSONAL')
                    OR (r.scope_workspace_id = p.workspace_id AND r.scope_authority = 'WORKSPACE'))
            LEFT JOIN mentor_attempt a ON a.account_id = r.account_id AND a.request_id = r.id
                AND a.owner_kind = 'PERSONAL' AND a.request_version = r.version
            """;

    String MESSAGES = "SELECT " + TURN_COLUMNS + """
            , m.id AS "messageId", m.seq, m.kind, m.text, q.page_context AS "pageContext", m.created_at AS "createdAt"
            """ + TURNS + """
            JOIN mentor_message m ON m.account_id = q.account_id AND m.place_id = q.place_id
                AND m.request_id = q.request_id
            WHERE
            """ + PLACE;

    /** An account that never asked has no owner row yet, and reads the first generation. */
    @Query(value = """
            SELECT COALESCE((SELECT o.personal_scope_epoch FROM mentor_owner o WHERE o.account_id = :account), 0)
            """, nativeQuery = true)
    long scopeEpoch(@Param("account") long account);

    @Query(
            value = """
            SELECT p.id, max(p.last_seq) OVER () AS "latestSeq", max((SELECT m.created_at FROM mentor_message m
                WHERE m.account_id = p.account_id AND m.place_id = p.id AND m.kind = 'ANSWER'
                ORDER BY m.seq DESC LIMIT 1)) OVER () AS "lastAnswerAt"
            FROM mentor_place p WHERE
            """ + PLACE + " ORDER BY p.workspace_id IS NOT NULL, p.last_seq DESC, p.id LIMIT 1",
            nativeQuery = true)
    Optional<PlaceRow> place(@Param("account") long account, @Param("placeIds") UUID[] placeIds);

    @Query(value = "SELECT " + TURN_COLUMNS + TURNS + " WHERE " + PLACE + """
             AND p.id = :place AND r.state IN ('OPEN', 'RUNNING') ORDER BY q.seq
            """, nativeQuery = true)
    List<TurnRow> activeTurns(
            @Param("account") long account, @Param("placeIds") UUID[] placeIds, @Param("place") UUID place);

    @Query(value = "SELECT " + TURN_COLUMNS + TURNS + " WHERE " + PLACE + " AND r.id = :request", nativeQuery = true)
    Optional<TurnRow> turn(
            @Param("account") long account, @Param("placeIds") UUID[] placeIds, @Param("request") UUID request);

    @Query(value = MESSAGES + " AND m.seq < :before ORDER BY m.seq DESC LIMIT :limit", nativeQuery = true)
    List<MessageRow> messages(
            @Param("account") long account,
            @Param("placeIds") UUID[] placeIds,
            @Param("before") long before,
            @Param("limit") int limit);

    @Query(value = MESSAGES + " AND r.id = :request ORDER BY m.seq", nativeQuery = true)
    List<MessageRow> messagesForTurn(
            @Param("account") long account, @Param("placeIds") UUID[] placeIds, @Param("request") UUID request);

    interface PlaceRow {
        UUID getId();

        long getLatestSeq();

        @Nullable
        Instant getLastAnswerAt();
    }

    interface TurnRow {
        UUID getTurnId();

        UUID getPlaceId();

        String getClientEventId();

        String getRequestState();

        @Nullable
        String getEndReason();

        Instant getOpenedAt();

        @Nullable
        Instant getSettledAt();

        int getClaims();

        boolean getRunning();
    }

    interface MessageRow extends TurnRow {
        UUID getMessageId();

        long getSeq();

        String getKind();

        String getText();

        @Nullable
        String getPageContext();

        Instant getCreatedAt();
    }
}
