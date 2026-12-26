package de.tum.cit.aet.hephaestus.work.submission;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The statements of a submission. Each names the workspace; the database triggers hold the rules of every writer. */
public interface TeamSubmissionRepository extends Repository<TeamItem, Long> {

    record ItemRow(
            long itemId, String kind, @Nullable String title, UUID versionId, int sequence, Instant submittedAt) {}

    /** For each standing item of the team, its newest version that can still be read; newest submission first. */
    @NativeQuery("""
            SELECT newest.item_id, newest.kind, newest.title, newest.version_id, newest.sequence_number,
                   newest.submitted_at
            FROM (
                SELECT DISTINCT ON (i.id) i.id AS item_id, i.kind, v.title, v.id AS version_id, v.sequence_number,
                       v.submitted_at
                FROM team_item i
                JOIN team_item_version v ON v.item_id = i.id AND v.workspace_id = i.workspace_id
                WHERE i.workspace_id = :workspaceId AND i.team_id = :teamId AND i.removed_at IS NULL
                  AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()
                ORDER BY i.id, v.sequence_number DESC
            ) newest
            ORDER BY newest.submitted_at DESC, newest.item_id DESC
            """)
    List<ItemRow> findItems(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** Which selected versions still belong to standing items of the team and are available now. */
    @NativeQuery("""
            SELECT v.id FROM team_item_version v
            JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
            WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId AND i.removed_at IS NULL
              AND v.id IN (:versionIds) AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()
            """)
    List<UUID> findAvailableVersionIds(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("versionIds") Collection<UUID> versionIds);

    /** The team's standing items with an available version whose snapshot carries the source key. */
    @NativeQuery("""
            SELECT DISTINCT i.id FROM team_item i
            JOIN team_item_version v ON v.item_id = i.id AND v.workspace_id = i.workspace_id
            JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id
            WHERE i.workspace_id = :workspaceId AND i.team_id = :teamId AND i.removed_at IS NULL
              AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp() AND s.source_key = :sourceKey
            """)
    List<Long> findItemIdsWithSource(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("sourceKey") UUID sourceKey);

    /** The kind of the team's standing item; empty for any other id. */
    @NativeQuery("SELECT kind FROM team_item WHERE workspace_id = :workspaceId AND team_id = :teamId"
            + " AND id = :itemId AND removed_at IS NULL")
    Optional<String> findStandingKind(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("itemId") long itemId);

    /** As {@link #findStandingKind}, and holds the item against another submission and its removal. */
    @NativeQuery("SELECT kind FROM team_item WHERE workspace_id = :workspaceId AND team_id = :teamId"
            + " AND id = :itemId AND removed_at IS NULL FOR NO KEY UPDATE")
    Optional<String> lockStandingKind(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("itemId") long itemId);

    /**
     * Makes the submissions of one team wait for each other until the transaction ends, so that a retry finds what its
     * first attempt stored, also where that attempt started a new item. Only a submission takes this lock.
     */
    @NativeQuery("SELECT count(*) FROM (SELECT pg_advisory_xact_lock(hashtextextended("
            + "'team_submission:' || CAST(:workspaceId AS text) || ':' || CAST(:teamId AS text), 0))) AS held")
    long lockTeamSubmissions(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId);

    /** Share-locks the team's version that a request key made. */
    @NativeQuery("SELECT v.id FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId AND v.request_key = :requestKey"
            + " ORDER BY v.id FOR SHARE OF v")
    List<UUID> lockByRequestKey(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("requestKey") UUID requestKey);

    /** Share-locks the item's newest version, ended or not. */
    @NativeQuery("SELECT id FROM team_item_version WHERE workspace_id = :workspaceId AND item_id = :itemId"
            + " ORDER BY sequence_number DESC LIMIT 1 FOR SHARE")
    Optional<UUID> lockNewest(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /**
     * A stored version. Everything below {@code available} describes its content, which an ended version no longer has.
     *
     * @param extent how much of the page the submitter sent; null where it is not known
     * @param contentSha256 the digest of its main snapshot
     */
    record StoredVersion(
            UUID versionId,
            long itemId,
            String kind,
            int sequence,
            @Nullable Long submittedBy,
            Instant submittedAt,
            Instant expiresAt,
            @Nullable String extent,
            boolean available,
            @Nullable String title,
            @Nullable String contentSha256,
            @Nullable String liveLink,
            @Nullable UUID sourceKey,
            @Nullable String noteText,
            @Nullable Boolean noteShared) {}

    /** Read after its lock, in its own statement: a read joined to the lock could answer from before the wait. */
    @NativeQuery("""
            SELECT v.id, v.item_id, i.kind, v.sequence_number, v.submitted_by, v.submitted_at, v.expires_at,
                   v.extent, v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp(), v.title, s.content_sha256,
                   s.live_link, s.source_key, c.text, c.shared_with_review
            FROM team_item_version v
            JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id
            LEFT JOIN team_snapshot s
                ON s.version_id = v.id AND s.workspace_id = v.workspace_id AND s.snapshot_key = :snapshotKey
            LEFT JOIN team_context c ON c.version_id = v.id AND c.workspace_id = v.workspace_id
            WHERE v.workspace_id = :workspaceId AND v.id = :versionId
            """)
    StoredVersion findVersion(
            @Param("workspaceId") long workspaceId,
            @Param("versionId") UUID versionId,
            @Param("snapshotKey") String snapshotKey);

    @NativeQuery("INSERT INTO team_item(workspace_id, team_id, kind, created_at)"
            + " VALUES (:workspaceId, :teamId, :kind, statement_timestamp()) RETURNING id")
    long insertItem(@Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("kind") String kind);

    record VersionTimes(Instant submittedAt, Instant expiresAt) {}

    record NewVersion(
            UUID id,
            long workspaceId,
            long itemId,
            int sequence,
            long submittedBy,
            UUID requestKey,
            int retentionDays,
            @Nullable Instant keepUntil,
            @Nullable String title,
            @Nullable String extent) {}

    /**
     * Inserts the version, which ends at the keep-until or after the retention days, whichever is earlier. Empty when
     * the keep-until has passed: the workspace keeps no new work. One statement, so one clock decides both.
     */
    @NativeQuery("""
            INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,
                request_key, state, expires_at, title, extent)
            SELECT :#{#row.id()}, :#{#row.workspaceId()}, :#{#row.itemId()}, :#{#row.sequence()},
                :#{#row.submittedBy()}, statement_timestamp(), :#{#row.requestKey()}, 'AVAILABLE',
                LEAST(statement_timestamp() + make_interval(days => :#{#row.retentionDays()}),
                    COALESCE(CAST(:#{#row.keepUntil()} AS timestamptz), CAST('infinity' AS timestamptz))),
                CAST(:#{#row.title()} AS text), CAST(:#{#row.extent()} AS text)
             WHERE CAST(:#{#row.keepUntil()} AS timestamptz) IS NULL
                OR CAST(:#{#row.keepUntil()} AS timestamptz) > statement_timestamp()
            RETURNING submitted_at, expires_at
            """)
    Optional<VersionTimes> insertVersion(@Param("row") NewVersion row);

    /** The document as the member previewed it: its content is the normalized document that the tool made. */
    @SuppressWarnings("ArrayRecordComponent") // The parameters of one insert, never compared.
    record NewSnapshot(
            UUID id,
            long workspaceId,
            UUID versionId,
            String key,
            String entryRoute,
            byte[] content,
            String mediaType,
            String contentSha256,
            String normalizerId,
            int normalizerVersion,
            @Nullable String liveLink,
            @Nullable UUID sourceKey,
            String limitations) {}

    @Modifying
    @NativeQuery("""
            INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,
                media_type, content_sha256, normalizer_id, normalizer_version, normalized_by, source_how, live_link,
                source_key, limitations)
            VALUES (:#{#row.id()}, :#{#row.workspaceId()}, :#{#row.versionId()}, :#{#row.key()}, 'MAIN',
                :#{#row.entryRoute()}, :#{#row.content()}, :#{#row.mediaType()}, :#{#row.contentSha256()},
                :#{#row.normalizerId()}, :#{#row.normalizerVersion()}, 'CLIENT', 'MEMBER_SUPPLIED',
                CAST(:#{#row.liveLink()} AS text), CAST(:#{#row.sourceKey()} AS uuid),
                CAST(:#{#row.limitations()} AS jsonb))
            """)
    void insertSnapshot(@Param("row") NewSnapshot row);

    /** @param elements a JSON array of the elements, with the field names that the column list names */
    @Modifying
    @NativeQuery("""
            INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, parent_element_id, text,
                first_line, last_line)
            SELECT gen_random_uuid(), :workspaceId, :snapshotId, e."elementId", e."kind", e."label",
                e."parentElementId", e."text", e."firstLine", e."lastLine"
            FROM jsonb_to_recordset(CAST(:elements AS jsonb)) AS e("elementId" text, "kind" text, "label" text,
                "parentElementId" text, "text" text, "firstLine" integer, "lastLine" integer)
            """)
    void insertElements(
            @Param("workspaceId") long workspaceId,
            @Param("snapshotId") UUID snapshotId,
            @Param("elements") String elements);

    @Modifying
    @NativeQuery("INSERT INTO team_context(id, workspace_id, version_id, text, shared_with_review)"
            + " VALUES (gen_random_uuid(), :workspaceId, :versionId, :text, :sharedWithReview)")
    void insertContext(
            @Param("workspaceId") long workspaceId,
            @Param("versionId") UUID versionId,
            @Param("text") String text,
            @Param("sharedWithReview") boolean sharedWithReview);
}
