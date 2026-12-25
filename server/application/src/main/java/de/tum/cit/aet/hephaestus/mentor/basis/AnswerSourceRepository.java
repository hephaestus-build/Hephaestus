package de.tum.cit.aet.hephaestus.mentor.basis;

import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Only the read record of an answer. The feedback rows of the shared table are outside this repository. */
public interface AnswerSourceRepository extends Repository<ConversationEntry, UUID> {

    /**
     * Binds the entries among {@code ids} that are not erased to the basis, at the revision they have now. An erased
     * entry releases no words, so it is no source. A source that the basis already holds keeps its first revision.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO text_source (workspace_id, basis_id, source_kind, entry_id, source_revision)
            SELECT e.workspace_id, :basisId, 'ENTRY', e.id, CAST(e.revision AS varchar)
            FROM conversation_entry e
            WHERE e.workspace_id = :workspaceId AND e.id = ANY(CAST(:ids AS uuid[])) AND e.redacted_at IS NULL
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int bindEntries(@Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId, @Param("ids") UUID[] ids);

    /** Whether an entry that the basis read was erased since. */
    @Query(value = """
            SELECT EXISTS (SELECT 1 FROM text_source b
                JOIN conversation_entry s ON s.id = b.entry_id AND s.workspace_id = b.workspace_id
                WHERE b.workspace_id = :workspaceId AND b.basis_id = :basisId AND b.source_kind = 'ENTRY'
                  AND s.redacted_at IS NOT NULL)
            """, nativeQuery = true)
    boolean hasErasedEntry(@Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId);

    /**
     * Whether the attempt of edge {@code b} opened the archive file that the edge names, as a predicate. The server sees
     * only the calls, so it counts every call that could have shown the file:
     *
     * <ul>
     *   <li>a {@code read} whose path names the file anywhere: relative, absolute, a {@code file://} URL, with {@code
     *       ./}, {@code ..} or {@code /.} segments, or with the {@code @} prefix;
     *   <li>a {@code read} without a path, which includes a call whose arguments an earlier erasure removed;
     *   <li>any {@code bash} call.
     * </ul>
     *
     * Of one opened file, the model saw every source in it. A fetch or a load is the attempt's own call, so its row always
     * counts.
     */
    String READ_FILE = """
            (b.via <> 'ARCHIVE' OR EXISTS (
                SELECT 1 FROM conversation_entry c
                CROSS JOIN LATERAL jsonb_array_elements(
                    CASE WHEN jsonb_typeof(c.payload -> 'message' -> 'content') = 'array'
                         THEN c.payload -> 'message' -> 'content' ELSE '[]'::jsonb END) AS k(block)
                WHERE c.basis_id = b.basis_id AND c.workspace_id = b.workspace_id AND c.kind = 'ANSWER'
                  AND k.block ->> 'type' = 'toolCall'
                  AND (k.block ->> 'name' = 'bash'
                       OR (k.block ->> 'name' = 'read'
                           AND (NULLIF(k.block -> 'arguments' ->> 'path', '') IS NULL
                                OR strpos(k.block -> 'arguments' ->> 'path', b.file) > 0)))))
            """;

    /**
     * Binds these sources of one archive file, or of one fetched document, to the basis: each id with the revision at
     * its place. A row that the basis already holds stays.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO text_source
                (workspace_id, basis_id, turn_id, source_kind, read_id, via, file, source_revision)
            SELECT :workspaceId, :basisId, :turnId, :kind, s.id, :via, :file, s.revision
            FROM unnest(CAST(:ids AS varchar[]), CAST(:revisions AS varchar[])) AS s(id, revision)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int bindDocument(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("kind") String kind,
            @Param("via") String via,
            @Param("file") String file,
            @Param("ids") String[] ids,
            @Param("revisions") String[] revisions);

    /**
     * Binds a loaded source to the basis at its revision. A row that the basis already holds stays, so a second load of
     * the source keeps the revision of the first.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO text_source
                (workspace_id, basis_id, turn_id, source_kind, read_id, via, file, source_revision)
            VALUES (:workspaceId, :basisId, :turnId, :kind, CAST(:id AS varchar), 'LOAD', '', :revision)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int bindLoad(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("kind") String kind,
            @Param("id") long id,
            @Param("revision") String revision);

    /**
     * The entries whose attempt read one of these sources, erased ones too: every entry of a basis that holds a row of
     * one of them, when the attempt fetched or loaded it, or opened the row's archive file ({@link #READ_FILE}). A
     * repository counts only when the attempt loaded it: a document names the people on the items that it holds.
     */
    @Query(value = """
            SELECT DISTINCT e.id FROM text_source b
            JOIN conversation_entry e ON e.basis_id = b.basis_id AND e.workspace_id = b.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS varchar[]))
              AND (b.source_kind <> 'REPOSITORY' OR b.via = 'LOAD')
              AND
            """ + READ_FILE, nativeQuery = true)
    List<UUID> findEntriesThatRead(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("ids") String[] ids);

    /** {@link #findEntriesThatRead}, only of entries in the owner's conversations. */
    @Query(value = """
            SELECT DISTINCT e.id FROM text_source b
            JOIN conversation_entry e ON e.basis_id = b.basis_id AND e.workspace_id = b.workspace_id
            JOIN conversation o ON o.id = e.conversation_id AND o.workspace_id = e.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS varchar[]))
              AND o.account_id = :owner
              AND
            """ + READ_FILE, nativeQuery = true)
    List<UUID> findEntriesThatReadIn(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("ids") String[] ids,
            @Param("owner") long owner);

    /**
     * The accounts of the turns not ended whose current attempt holds a row of one of these sources: the conversations
     * that may still be writing from them.
     */
    @Query(value = """
            SELECT DISTINCT c.account_id FROM text_source b
            JOIN conversation_turn u ON u.basis_id = b.basis_id AND u.workspace_id = b.workspace_id
            JOIN conversation c ON c.id = u.conversation_id AND c.workspace_id = u.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS varchar[]))
              AND u.status NOT IN ('DONE', 'FAILED')
            """, nativeQuery = true)
    List<Long> findAccountsOfOpenReaders(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("ids") String[] ids);

    /** One version per turn. Its immutable anchors name the exact elements and observation revisions. */
    @Modifying
    @Query(value = """
            INSERT INTO text_source
                (workspace_id, basis_id, turn_id, source_kind, read_id, via, file, source_revision)
            VALUES (:workspaceId, :basisId, :turnId, 'TEAM_EVIDENCE', CAST(:item AS varchar), 'SITUATION', '', :version)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void bindTeamEvidence(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("item") long item,
            @Param("version") String version);

    /**
     * Binds the person's goal, which the situation gave to the attempt. An attempt that reads a later goal names that
     * one. An attempt that reads no goal any more keeps the earlier one, which its first context held.
     */
    @Modifying
    @Query(value = """
            INSERT INTO text_source
                (workspace_id, basis_id, turn_id, source_kind, read_id, via, file, source_revision)
            VALUES (:workspaceId, :basisId, :turnId, 'GOAL', :goal, 'SITUATION', '', NULL)
            ON CONFLICT (basis_id) WHERE source_kind = 'GOAL'
                DO UPDATE SET read_id = excluded.read_id
            """, nativeQuery = true)
    void bindGoal(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("goal") String goal);

    /** The goal that each of these bases read, if it read one. */
    @Query(value = """
            SELECT basis_id AS basis, source_id AS goal FROM text_source
            WHERE workspace_id = :workspaceId AND basis_id IN (:basisIds) AND source_kind = 'GOAL'
            """, nativeQuery = true)
    List<GoalRead> goalsOf(@Param("workspaceId") long workspaceId, @Param("basisIds") Collection<UUID> basisIds);

    interface GoalRead {
        UUID getBasis();

        String getGoal();
    }

    @Query(value = """
            SELECT turn_id AS turnId, CAST(source_id AS bigint) AS item, source_revision AS version FROM text_source
            WHERE workspace_id = :workspaceId AND basis_id = :basisId AND source_kind = 'TEAM_EVIDENCE'
            """, nativeQuery = true)
    Optional<TeamRead> teamEvidence(@Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId);

    interface TeamRead {
        UUID getTurnId();

        long getItem();

        String getVersion();
    }

    /** The sources of this kind that the basis read. */
    @Query(value = """
            SELECT DISTINCT CAST(source_id AS bigint) FROM text_source
            WHERE workspace_id = :workspaceId AND basis_id = :basisId AND source_kind = :kind
            """, nativeQuery = true)
    List<Long> findSourceIds(
            @Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId, @Param("kind") String kind);

    /** The sources of this kind that any basis of the workspace holds. */
    @Query(value = """
            SELECT DISTINCT source_id FROM text_source
            WHERE workspace_id = :workspaceId AND turn_id IS NOT NULL AND source_kind = :kind
            """, nativeQuery = true)
    List<String> findSources(@Param("workspaceId") long workspaceId, @Param("kind") String kind);

    @Modifying
    @Query(value = """
            DELETE FROM text_source
            WHERE workspace_id = :workspaceId AND source_kind = 'PERSON' AND source_id = ANY(CAST(:userIds AS varchar[]))
            """, nativeQuery = true)
    int deletePeople(@Param("workspaceId") long workspaceId, @Param("userIds") String[] userIds);
}
