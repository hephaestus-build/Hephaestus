package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.WorkspaceAgnostic;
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
 * The SQL of a person's app questions, under the owner that {@link MentorIntake} binds. Row-level security limits
 * every statement to that account's rows, and each one names the account too.
 */
@WorkspaceAgnostic(
        "An app question belongs to its account; row-level security scopes it, and only person erasure removes it")
public interface MentorAppQuestionRepository extends Repository<MentorMessage, UUID> {
    /** The question that an earlier ask stored under a client event id, with its request, or the tombstone of its source. */
    record Asked(
            UUID sourceId,
            String sourceState,
            @Nullable UUID requestId,
            @Nullable String requestState,
            @Nullable UUID questionId,
            @Nullable UUID placeId,
            @Nullable Long placeWorkspace,
            @Nullable String text,
            @Nullable UUID parentId) {}

    /** A question as an ask stores it: its number in the place, its words and the page it was asked from. */
    record NewQuestion(
            UUID id,
            long account,
            UUID place,
            String event,
            UUID request,
            @Nullable UUID parent,
            long seq,
            String text,
            @Nullable String pageContext) {}

    /** A message as a delete finds it, with its place. */
    record Found(String kind, String placeKind, @Nullable Long placeWorkspace, boolean workspacePurged) {}

    /** A question's request and source, which a delete fences and marks deleted. */
    record Withdrawn(UUID requestId, UUID sourceId) {}

    @Query(value = """
            SELECT s.id AS sourceId, s.state AS sourceState, r.id AS requestId, r.state AS requestState, m.id AS questionId,
                m.place_id AS placeId, p.workspace_id AS placeWorkspace, m.text AS text, m.parent_message_id AS parentId
            FROM mentor_source s
            LEFT JOIN mentor_request r ON r.account_id = s.account_id AND r.owner_kind = 'PERSONAL' AND r.source_id = s.id
            LEFT JOIN mentor_message m ON m.account_id = s.account_id AND m.request_id = r.id AND m.kind = 'QUESTION'
            LEFT JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id
            WHERE s.account_id = :account AND s.owner_kind = 'PERSONAL' AND s.transport = 'APP'
                AND s.native_message_id = :event
            """, nativeQuery = true)
    Optional<Asked> asked(@Param("account") long account, @Param("event") String clientEventId);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_place(id, account_id, kind, workspace_id, last_seq, created_at)
            VALUES (:id, :account, 'APP', :workspace, 0, clock_timestamp())
            """, nativeQuery = true)
    int insertPlace(@Param("id") UUID id, @Param("account") long account, @Param("workspace") @Nullable Long workspace);

    /** Whether the parent is a top-level question of the place, which a thread question may reply to. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM mentor_message WHERE account_id = :account AND place_id = :place AND id = :parent
                AND kind = 'QUESTION' AND parent_message_id IS NULL)
            """, nativeQuery = true)
    boolean isThreadParent(@Param("account") long account, @Param("place") UUID place, @Param("parent") UUID parent);

    @Modifying
    @Query(value = """
            INSERT INTO mentor_message(id, account_id, place_id, kind, native_id, request_id, parent_message_id, seq,
                text, page_context, created_at)
            VALUES (:#{#q.id()}, :#{#q.account()}, :#{#q.place()}, 'QUESTION', :#{#q.event()}, :#{#q.request()},
                :#{#q.parent()}, :#{#q.seq()}, :#{#q.text()}, :#{#q.pageContext()}, clock_timestamp())
            """, nativeQuery = true)
    int insertQuestion(@Param("q") NewQuestion q);

    @Query(value = """
            SELECT m.kind AS kind, p.kind AS placeKind, p.workspace_id AS placeWorkspace,
                EXISTS (SELECT 1 FROM workspace w WHERE w.id = p.workspace_id AND w.status = 'PURGED') AS workspacePurged
            FROM mentor_message m JOIN mentor_place p ON p.account_id = m.account_id AND p.id = m.place_id
            WHERE m.account_id = :account AND m.id = :message
            """, nativeQuery = true)
    Optional<Found> find(@Param("account") long account, @Param("message") UUID message);

    /** The question's request and source, then those of its thread, in id order: the order that a delete locks them. */
    @Query(value = """
            SELECT r.id AS requestId, r.source_id AS sourceId
            FROM mentor_message m JOIN mentor_request r ON r.account_id = m.account_id AND r.owner_kind = 'PERSONAL'
                AND r.id = m.request_id
            WHERE m.account_id = :account AND m.kind = 'QUESTION' AND (m.id = :question OR m.parent_message_id = :question)
            ORDER BY r.source_id
            """, nativeQuery = true)
    List<Withdrawn> withdrawn(@Param("account") long account, @Param("question") UUID question);

    /** Every question of the place with its request and source, in source id order: the order that a delete locks them. */
    @Query(value = """
            SELECT r.id AS requestId, r.source_id AS sourceId
            FROM mentor_message m JOIN mentor_request r ON r.account_id = m.account_id AND r.owner_kind = 'PERSONAL'
                AND r.id = m.request_id
            WHERE m.account_id = :account AND m.place_id = :place AND m.kind = 'QUESTION'
            ORDER BY r.source_id
            """, nativeQuery = true)
    List<Withdrawn> withdrawnInPlace(@Param("account") long account, @Param("place") UUID place);

    /** The ids of the requests' messages: each question with its answer. */
    @Query(
            value =
                    "SELECT id FROM mentor_message WHERE account_id = :account AND request_id IN (:requests) ORDER BY id",
            nativeQuery = true)
    List<UUID> messageIds(@Param("account") long account, @Param("requests") Collection<UUID> requests);

    /** The ids of every message of the place. */
    @Query(
            value = "SELECT id FROM mentor_message WHERE account_id = :account AND place_id = :place ORDER BY id",
            nativeQuery = true)
    List<UUID> messageIdsInPlace(@Param("account") long account, @Param("place") UUID place);

    /** The messages of the requests: each question with its answer. */
    @Modifying
    @Query(
            value = "DELETE FROM mentor_message WHERE account_id = :account AND request_id IN (:requests)",
            nativeQuery = true)
    int deleteMessages(@Param("account") long account, @Param("requests") Collection<UUID> requests);
}
