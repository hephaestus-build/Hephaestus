package de.tum.cit.aet.hephaestus.conversation;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
interface BasisSourceEdgeRepository extends JpaRepository<BasisSourceEdge, BasisSourceEdge.Key> {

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

    /** Binds these sources of one archive file to the basis. A row that the basis already holds stays. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO basis_source_edge (workspace_id, basis_id, turn_id, source_kind, source_id, via, file)
            SELECT DISTINCT :workspaceId, :basisId, :turnId, :kind, s.id, 'ARCHIVE', :file
            FROM unnest(CAST(:ids AS bigint[])) AS s(id)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int bindArchiveFile(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("kind") String kind,
            @Param("file") String file,
            @Param("ids") Long[] ids);

    /** Binds the sources of one fetched document to the basis. A row that the basis already holds stays. */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO basis_source_edge (workspace_id, basis_id, turn_id, source_kind, source_id, via, file)
            SELECT DISTINCT :workspaceId, :basisId, :turnId, :kind, s.id, 'FETCH', ''
            FROM unnest(CAST(:ids AS bigint[])) AS s(id)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int bindFetch(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("kind") String kind,
            @Param("ids") Long[] ids);

    /**
     * Binds a loaded source to the basis at its revision. A row that the basis already holds stays, so a second load of
     * the source keeps the revision of the first.
     */
    @Modifying(flushAutomatically = true)
    @Query(value = """
            INSERT INTO basis_source_edge
                (workspace_id, basis_id, turn_id, source_kind, source_id, via, file, source_revision)
            VALUES (:workspaceId, :basisId, :turnId, :kind, :id, 'LOAD', '', :revision)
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
     * one of them, when the attempt fetched or loaded it, or opened the row's archive file ({@link #READ_FILE}).
     */
    @Query(value = """
            SELECT DISTINCT e.id FROM basis_source_edge b
            JOIN conversation_entry e ON e.basis_id = b.basis_id AND e.workspace_id = b.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS bigint[]))
              AND
            """ + READ_FILE, nativeQuery = true)
    List<UUID> findEntriesThatRead(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("ids") Long[] ids);

    /** {@link #findEntriesThatRead}, only of entries in the owner's conversations. */
    @Query(value = """
            SELECT DISTINCT e.id FROM basis_source_edge b
            JOIN conversation_entry e ON e.basis_id = b.basis_id AND e.workspace_id = b.workspace_id
            JOIN conversation o ON o.id = e.conversation_id AND o.workspace_id = e.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS bigint[]))
              AND o.account_id = :owner
              AND
            """ + READ_FILE, nativeQuery = true)
    List<UUID> findEntriesThatReadIn(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("ids") Long[] ids,
            @Param("owner") long owner);

    /**
     * The accounts of the turns not ended whose current attempt holds a row of one of these sources: the conversations
     * that may still be writing from them.
     */
    @Query(value = """
            SELECT DISTINCT c.account_id FROM basis_source_edge b
            JOIN conversation_turn u ON u.basis_id = b.basis_id AND u.workspace_id = b.workspace_id
            JOIN conversation c ON c.id = u.conversation_id AND c.workspace_id = u.workspace_id
            WHERE b.workspace_id = :workspaceId AND b.source_kind = :kind
              AND b.source_id = ANY(CAST(:ids AS bigint[]))
              AND u.status NOT IN ('DONE', 'FAILED')
            """, nativeQuery = true)
    List<Long> findAccountsOfOpenReaders(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("ids") Long[] ids);

    /** One version per turn. Its immutable anchors name the exact elements and observation revisions. */
    @Modifying
    @Query(value = """
            INSERT INTO basis_source_edge
                (workspace_id, basis_id, turn_id, source_kind, source_id, via, file, source_revision)
            VALUES (:workspaceId, :basisId, :turnId, 'TEAM_EVIDENCE', :item, 'SITUATION', '', :version)
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    void bindTeamEvidence(
            @Param("workspaceId") long workspaceId,
            @Param("basisId") UUID basisId,
            @Param("turnId") UUID turnId,
            @Param("item") long item,
            @Param("version") String version);

    @Query(value = """
            SELECT turn_id FROM basis_source_edge
            WHERE workspace_id = :workspaceId AND basis_id = :basisId AND source_kind = 'TEAM_EVIDENCE'
            """, nativeQuery = true)
    Optional<UUID> teamTurn(@Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId);

    interface TeamRead {
        UUID getTurnId();

        long getItemId();

        String getVersion();

        @Nullable
        UUID getObservation();
    }

    /** The bound version and each result the attempt read, including work with no results. */
    @Query(value = """
            SELECT t.id AS "turnId", b.source_id AS "itemId", b.source_revision AS "version",
                   CAST(a.anchor ->> 'revision' AS uuid) AS "observation"
            FROM basis_source_edge b
            JOIN conversation_turn t ON t.workspace_id = b.workspace_id AND t.id = b.turn_id AND t.basis_id = b.basis_id
            LEFT JOIN LATERAL jsonb_array_elements(t.anchors) AS a(anchor) ON a.anchor ->> 'kind' = 'OBSERVATION'
            WHERE b.workspace_id = :workspaceId AND b.source_kind = 'TEAM_EVIDENCE'
              AND t.account_id = :owner AND t.status = 'DONE'
            ORDER BY t.id
            """, nativeQuery = true)
    List<TeamRead> teamReads(@Param("workspaceId") long workspaceId, @Param("owner") long owner);

    /** The sources of this kind that the basis read. */
    @Query(value = """
            SELECT DISTINCT source_id FROM basis_source_edge
            WHERE workspace_id = :workspaceId AND basis_id = :basisId AND source_kind = :kind
            """, nativeQuery = true)
    List<Long> findSourceIds(
            @Param("workspaceId") long workspaceId, @Param("basisId") UUID basisId, @Param("kind") String kind);
}
