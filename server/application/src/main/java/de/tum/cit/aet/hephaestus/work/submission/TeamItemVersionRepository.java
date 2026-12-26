package de.tum.cit.aet.hephaestus.work.submission;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.submission.dto.TeamVersionDTO;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface TeamItemVersionRepository extends Repository<TeamItemVersion, UUID> {
    /** Of {@code itemIds}, the team items of the workspace that are not removed. */
    @Query(
            value = "SELECT id FROM team_item"
                    + " WHERE workspace_id = :workspaceId AND id IN (:itemIds) AND removed_at IS NULL",
            nativeQuery = true)
    List<Long> findStandingItemIds(@Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    /** The team of the workspace's item, or empty if the item is removed or the workspace has none with this id. */
    @Query(
            value = "SELECT team_id FROM team_item"
                    + " WHERE workspace_id = :workspaceId AND id = :itemId AND removed_at IS NULL",
            nativeQuery = true)
    Optional<UUID> findStandingItemTeam(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The kind of the workspace's team item, or empty if the item is removed or the workspace has none with this id. */
    @Query(
            value = "SELECT kind FROM team_item"
                    + " WHERE workspace_id = :workspaceId AND id = :itemId AND removed_at IS NULL",
            nativeQuery = true)
    Optional<String> findStandingItemKind(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /** The kinds of the workspace's standing items among the given ids. */
    @Query("""
        SELECT new de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository$ItemKindRow(i.id, i.kind)
        FROM TeamItem i
        WHERE i.workspaceId = :workspaceId AND i.id IN :itemIds AND i.removedAt IS NULL
        """)
    List<ItemKindRow> findStandingItemKinds(
            @Param("workspaceId") long workspaceId, @Param("itemIds") Collection<Long> itemIds);

    record ItemKindRow(Long itemId, String kind) {}

    /** The time of the newest version of any standing item of each named team of the workspace. */
    @Query(value = """
        SELECT i.team_id AS "teamId", max(v.submitted_at) AS "submittedAt"
          FROM team_item i
          JOIN team_item_version v ON v.workspace_id = i.workspace_id AND v.item_id = i.id
         WHERE i.workspace_id = :workspaceId AND i.team_id IN (:teamIds) AND i.removed_at IS NULL
         GROUP BY i.team_id
        """, nativeQuery = true)
    List<TeamSubmission> findNewestSubmissions(
            @Param("workspaceId") long workspaceId, @Param("teamIds") Collection<UUID> teamIds);

    interface TeamSubmission {
        UUID getTeamId();

        Instant getSubmittedAt();
    }

    /** A standing team item, by its own id. */
    record StandingItemRow(UUID teamId, long teamItemId, String kind) {}

    /**
     * At most {@code perTeam} standing items of each named team of the workspace, by team, most recently created first.
     */
    @Query(value = """
        SELECT i.team_id, i.id, i.kind
          FROM (SELECT team_id, id, kind, row_number() OVER (PARTITION BY team_id ORDER BY id DESC) AS recency
                  FROM team_item
                 WHERE workspace_id = :workspaceId AND team_id IN (:teamIds) AND removed_at IS NULL) i
         WHERE i.recency <= :perTeam
         ORDER BY i.team_id, i.id DESC
        """, nativeQuery = true)
    List<StandingItemRow> findNewestStandingItems(
            @Param("workspaceId") long workspaceId,
            @Param("teamIds") Collection<UUID> teamIds,
            @Param("perTeam") int perTeam);

    /**
     * The version if it is available now, by the database clock, and belongs to the workspace's standing item of this
     * kind. A team's removal removes its items in the same transaction, so a standing item has a standing team.
     */
    @Query(
            value = "SELECT v.sequence_number FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND v.item_id = :itemId"
                    + " AND i.kind = :kind AND i.removed_at IS NULL"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()",
            nativeQuery = true)
    Optional<Integer> findAvailableSequence(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("kind") String kind,
            @Param("versionId") UUID versionId);

    /**
     * The newest version of the workspace's standing item that is available now, as {@link #findAvailableSequence}
     * reads it.
     */
    @Query(
            value = "SELECT v.id FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.item_id = :itemId AND i.removed_at IS NULL"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
                    + " ORDER BY v.sequence_number DESC LIMIT 1",
            nativeQuery = true)
    Optional<UUID> findNewestAvailable(@Param("workspaceId") long workspaceId, @Param("itemId") long itemId);

    /**
     * Every element of every snapshot of the version, with its snapshot, in line order, while the version is available
     * as {@link #findAvailableSequence} reads it. A snapshot without elements comes as one row with no element. One
     * statement, so an end that commits beside it is either read or not.
     */
    @Query(
            value = "SELECT s.snapshot_key AS \"snapshotKey\", s.role AS \"role\","
                    + " CAST(s.limitations AS text) AS \"limitations\", v.extent AS \"extent\","
                    + " e.element_id AS \"elementId\", e.text AS \"text\", e.first_line AS \"firstLine\","
                    + " e.last_line AS \"lastLine\""
                    + " FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
                    + " LEFT JOIN team_element e ON e.snapshot_id = s.id AND e.workspace_id = s.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND v.item_id = :itemId"
                    + " AND i.kind = :kind AND i.removed_at IS NULL"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
                    + " ORDER BY s.snapshot_key, e.first_line",
            nativeQuery = true)
    List<SnapshotLine> findAvailableSnapshotLines(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("kind") String kind,
            @Param("versionId") UUID versionId);

    /**
     * The document of the version's main snapshot and the normalizer that read it, while the version is available as
     * {@link #findAvailableSequence} reads it. Empty for a snapshot without a normalized document.
     */
    @Query(
            value = "SELECT s.normalizer_id AS \"normalizerId\", s.normalizer_version AS \"normalizerVersion\","
                    + " COALESCE(s.normalized, s.content) AS \"document\""
                    + " FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND v.item_id = :itemId"
                    + " AND i.kind = :kind AND i.removed_at IS NULL"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
                    + " AND s.role = 'MAIN' AND s.normalizer_id IS NOT NULL AND s.normalizer_version IS NOT NULL",
            nativeQuery = true)
    Optional<MainDocument> findAvailableMainDocument(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("kind") String kind,
            @Param("versionId") UUID versionId);

    interface MainDocument {
        String getNormalizerId();

        int getNormalizerVersion();

        byte[] getDocument();
    }

    interface SnapshotLine {
        String getSnapshotKey();

        String getRole();

        String getLimitations();

        /** The version's extent, the same on each of its rows. */
        @Nullable
        String getExtent();

        @Nullable
        String getElementId();

        @Nullable
        String getText();

        @Nullable
        Integer getFirstLine();

        @Nullable
        Integer getLastLine();
    }

    /**
     * Every element of every snapshot of the version, while the version is available as {@link
     * #findAvailableSequence} reads it. Elements never change, so a citation's element read here is the one that the
     * review saw.
     */
    @Query(
            value = "SELECT s.snapshot_key AS \"snapshotKey\", s.role AS \"role\", e.element_id AS \"elementId\","
                    + " e.kind AS \"kind\", e.label AS \"label\","
                    + " e.first_line AS \"firstLine\", e.last_line AS \"lastLine\""
                    + " FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
                    + " JOIN team_element e ON e.snapshot_id = s.id AND e.workspace_id = s.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND v.item_id = :itemId"
                    + " AND i.kind = :kind AND i.removed_at IS NULL"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()",
            nativeQuery = true)
    List<ElementLines> findAvailableElements(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("kind") String kind,
            @Param("versionId") UUID versionId);

    /**
     * The elements of the version's main snapshot among {@code elementIds}, with their text, while the version is
     * available as {@link #findAvailableElements} reads it. An id that the snapshot does not hold has no row.
     */
    @Query(
            value = "SELECT e.element_id AS \"elementId\", e.kind AS \"kind\", e.label AS \"label\","
                    + " e.text AS \"text\""
                    + " FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
                    + " AND s.role = 'MAIN'"
                    + " JOIN team_element e ON e.snapshot_id = s.id AND e.workspace_id = s.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND v.item_id = :itemId"
                    + " AND i.removed_at IS NULL AND e.element_id IN (:elementIds)"
                    + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()",
            nativeQuery = true)
    List<ElementText> findAvailableMainElements(
            @Param("workspaceId") long workspaceId,
            @Param("itemId") long itemId,
            @Param("versionId") UUID versionId,
            @Param("elementIds") Collection<String> elementIds);

    interface ElementText {
        String getElementId();

        String getKind();

        String getLabel();

        String getText();
    }

    interface ElementLines {
        String getSnapshotKey();

        String getRole();

        String getElementId();

        String getKind();

        String getLabel();

        int getFirstLine();

        int getLastLine();
    }

    /** Share-locks the version until the transaction ends; a missing one locks nothing. */
    @Query(
            value = "SELECT id FROM team_item_version WHERE workspace_id = :workspaceId AND id = :versionId FOR SHARE",
            nativeQuery = true)
    List<UUID> lockForShare(@Param("workspaceId") long workspaceId, @Param("versionId") UUID versionId);

    @Query(
            value = "SELECT v.id FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId AND v.id IN (:versionIds)"
                    + " ORDER BY v.id FOR SHARE OF v",
            nativeQuery = true)
    List<UUID> lockOfTeamForShare(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("versionIds") Collection<UUID> versionIds);

    /** The versions of the workspace among {@code versionIds}, each ended or not, by the database clock. */
    @Query(
            value = "SELECT id AS \"versionId\", item_id AS \"itemId\","
                    + " (state <> 'AVAILABLE' OR expires_at <= clock_timestamp()) AS \"ended\" FROM team_item_version"
                    + " WHERE workspace_id = :workspaceId AND id IN (:versionIds)",
            nativeQuery = true)
    List<VersionEnd> findEnds(@Param("workspaceId") long workspaceId, @Param("versionIds") Collection<UUID> versionIds);

    @Query(value = """
        SELECT v.id AS "versionId", i.id AS "itemId"
        FROM team_item_version v
        JOIN team_item t ON t.id=v.item_id AND t.workspace_id=v.workspace_id
        JOIN item i ON i.source_id=t.id AND i.workspace_id=t.workspace_id AND i.kind=t.kind
        WHERE v.workspace_id=:workspaceId AND t.team_id=:teamId
          AND v.id IN (:versionIds)
        """, nativeQuery = true)
    List<VersionItem> findTeamItems(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("versionIds") Collection<UUID> versionIds);

    /** The team item of the workspace's versions among {@code versionIds}, in any state. */
    @Query(
            value = "SELECT id AS \"versionId\", item_id AS \"itemId\" FROM team_item_version"
                    + " WHERE workspace_id = :workspaceId AND id IN (:versionIds)",
            nativeQuery = true)
    List<VersionItem> findItems(
            @Param("workspaceId") long workspaceId, @Param("versionIds") Collection<UUID> versionIds);

    interface VersionItem {
        UUID getVersionId();

        long getItemId();
    }

    /**
     * The accounts that submitted a version, in any state, of each of the workspace's items of {@code kind} among
     * {@code itemIds}. A version whose submitter was erased names no one.
     */
    @Query(
            value = "SELECT DISTINCT v.item_id AS \"itemId\", v.submitted_by AS \"accountId\""
                    + " FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND i.kind = :kind AND v.item_id IN (:itemIds)"
                    + " AND v.submitted_by IS NOT NULL",
            nativeQuery = true)
    List<Submitter> findSubmitters(
            @Param("workspaceId") long workspaceId,
            @Param("kind") String kind,
            @Param("itemIds") Collection<Long> itemIds);

    interface Submitter {
        long getItemId();

        long getAccountId();
    }

    /**
     * The title of each version of the workspace among {@code versionIds} that is available now, by the database clock,
     * on a team item that is not removed, and that has a title. One statement, so an end that commits beside it is
     * either read or not. A public constant, so the database tier runs this statement itself.
     */
    String AVAILABLE_TITLES = "SELECT v.id AS \"versionId\", v.item_id AS \"itemId\", v.title AS \"title\""
            + " FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " WHERE v.workspace_id = :workspaceId AND v.id IN (:versionIds) AND v.title <> ''"
            + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp() AND i.removed_at IS NULL";

    @Query(value = AVAILABLE_TITLES, nativeQuery = true)
    List<VersionTitle> findAvailableTitles(
            @Param("workspaceId") long workspaceId, @Param("versionIds") Collection<UUID> versionIds);

    interface VersionTitle {
        UUID getVersionId();

        long getItemId();

        String getTitle();
    }

    /**
     * The team's versions after a position, newest submission first, in any state. A version is available as
     * {@link #findAvailableSequence} reads it. Its title is read only then, because a version can expire before the job
     * that ends it deletes the title.
     */
    @NativeQuery("SELECT v.id, v.item_id, v.sequence_number,"
            + " CASE WHEN a.available THEN NULLIF(v.title, '') END AS title, v.submitted_at, a.available"
            + " FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " CROSS JOIN LATERAL (SELECT v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
            + " AND i.removed_at IS NULL AS available) a"
            + " WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId"
            + " AND (v.submitted_at, v.id) < (:submittedAt, :versionId)"
            + " ORDER BY v.submitted_at DESC, v.id DESC LIMIT :limit")
    List<TeamVersionDTO> findOfTeamBefore(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("submittedAt") Instant submittedAt,
            @Param("versionId") UUID versionId,
            @Param("limit") int limit);

    /** The team's version as {@link #findOfTeamBefore} lists it; empty where the team has none with this id. */
    @NativeQuery("SELECT v.id, v.item_id, v.sequence_number,"
            + " CASE WHEN a.available THEN NULLIF(v.title, '') END AS title, v.submitted_at, a.available"
            + " FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " CROSS JOIN LATERAL (SELECT v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
            + " AND i.removed_at IS NULL AS available) a"
            + " WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId AND v.id = :versionId")
    Optional<TeamVersionDTO> findOfTeam(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("versionId") UUID versionId);

    /** The snapshots of the version with their captured content, while it is available as {@link #findOfTeam} reads it. */
    @NativeQuery("SELECT s.id AS \"snapshotId\", s.content AS \"content\","
            + " CAST(s.limitations AS text) AS \"limitations\""
            + " FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
            + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND i.removed_at IS NULL"
            + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
            + " ORDER BY s.role, s.snapshot_key")
    List<SnapshotContent> findAvailableContent(
            @Param("workspaceId") long workspaceId, @Param("versionId") UUID versionId);

    interface SnapshotContent {
        UUID getSnapshotId();

        byte[] getContent();

        /** What the capture left out, stored as {@code [{"code": …, "count": …}]}. */
        String getLimitations();
    }

    /** The elements of the version's snapshots, in line order, while it is available as {@link #findOfTeam} reads it. */
    @NativeQuery("SELECT e.snapshot_id, e.element_id, e.kind, e.label, e.parent_element_id, e.text"
            + " FROM team_item_version v"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " JOIN team_snapshot s ON s.version_id = v.id AND s.workspace_id = v.workspace_id"
            + " JOIN team_element e ON e.snapshot_id = s.id AND e.workspace_id = s.workspace_id"
            + " WHERE v.workspace_id = :workspaceId AND v.id = :versionId AND i.removed_at IS NULL"
            + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp()"
            + " ORDER BY e.snapshot_id, e.first_line")
    List<SnapshotElement> findAvailableElementsWithText(
            @Param("workspaceId") long workspaceId, @Param("versionId") UUID versionId);

    record SnapshotElement(
            UUID snapshotId,
            String elementId,
            String kind,
            String label,
            @Nullable String parentElementId,
            String text) {}

    /** The number of each version of the workspace among {@code versionIds} in its item, in any state. */
    @Query(
            value = "SELECT id AS \"versionId\", item_id AS \"itemId\", sequence_number AS \"number\""
                    + " FROM team_item_version WHERE workspace_id = :workspaceId AND id IN (:versionIds)",
            nativeQuery = true)
    List<VersionNumber> findNumbers(
            @Param("workspaceId") long workspaceId, @Param("versionIds") Collection<UUID> versionIds);

    interface VersionNumber {
        UUID getVersionId();

        long getItemId();

        int getNumber();
    }

    /** The matching snapshot ids in the workspace, without loading the snapshots' content. */
    @NativeQuery("SELECT s.id AS \"snapshotId\", s.version_id AS \"versionId\", s.snapshot_key AS \"snapshotKey\""
            + " FROM team_snapshot s WHERE s.workspace_id = :workspaceId"
            + " AND s.version_id IN (:versionIds) AND s.snapshot_key IN (:snapshotKeys)")
    List<SnapshotId> findSnapshotIds(
            @Param("workspaceId") long workspaceId,
            @Param("versionIds") Collection<UUID> versionIds,
            @Param("snapshotKeys") Collection<String> snapshotKeys);

    interface SnapshotId {
        UUID getSnapshotId();

        UUID getVersionId();

        String getSnapshotKey();
    }

    /**
     * The label of each element of the workspace in {@code snapshotIds} whose id is among {@code elementIds}, while its
     * version is available now, by the database clock, on a team item that is not removed. The expiry date is read as
     * well as the state, because it passes without a write and the element rows stay until the job ends the version.
     * One statement, so an end that commits beside it is either read or not.
     */
    @NativeQuery("SELECT e.snapshot_id, e.element_id, e.label FROM team_element e"
            + " JOIN team_snapshot s ON s.id = e.snapshot_id AND s.workspace_id = e.workspace_id"
            + " JOIN team_item_version v ON v.id = s.version_id AND v.workspace_id = s.workspace_id"
            + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
            + " WHERE e.workspace_id = :workspaceId AND e.snapshot_id IN (:snapshotIds)"
            + " AND e.element_id IN (:elementIds)"
            + " AND v.state = 'AVAILABLE' AND v.expires_at > clock_timestamp() AND i.removed_at IS NULL")
    List<ElementLabel> findAvailableLabels(
            @Param("workspaceId") long workspaceId,
            @Param("snapshotIds") Collection<UUID> snapshotIds,
            @Param("elementIds") Collection<String> elementIds);

    record ElementLabel(UUID snapshotId, String elementId, String label) {}

    interface VersionEnd {
        UUID getVersionId();

        long getItemId();

        boolean getEnded();
    }

    /**
     * Ends up to {@code limit} versions whose expiry date passed, by the database clock. It waits for no writer: a
     * version that another transaction holds is skipped, and a later call ends it.
     */
    @WorkspaceAgnostic("Expiry spans workspaces")
    @Modifying
    @Transactional(timeout = 30)
    @Query(value = """
                    WITH due AS MATERIALIZED (
                        SELECT id FROM team_item_version
                        WHERE state = 'AVAILABLE' AND expires_at <= now()
                        ORDER BY id LIMIT :limit FOR NO KEY UPDATE SKIP LOCKED
                    )
                    UPDATE team_item_version v SET state = 'EXPIRED', title = NULL FROM due WHERE v.id = due.id
                    """, nativeQuery = true)
    int expireDue(@Param("limit") int limit);

    /** Whether a version is still available although its expiry date passed, by the database clock. */
    @WorkspaceAgnostic("Expiry spans workspaces")
    @Query(
            value = "SELECT EXISTS (SELECT 1 FROM team_item_version"
                    + " WHERE state = 'AVAILABLE' AND expires_at <= now())",
            nativeQuery = true)
    boolean existsDue();

    /**
     * Locks the team's version until the transaction ends; empty where the team has none with this id. The lock is
     * {@code FOR NO KEY UPDATE}: a withdrawal changes no key of the row, so a write that only refers to the version
     * need not wait for it.
     */
    @NativeQuery(
            "SELECT v.id FROM team_item_version v"
                    + " JOIN team_item i ON i.id = v.item_id AND i.workspace_id = v.workspace_id"
                    + " WHERE v.workspace_id = :workspaceId AND i.team_id = :teamId AND v.id = :versionId FOR NO KEY UPDATE OF v")
    Optional<UUID> lockOfTeam(
            @Param("workspaceId") long workspaceId, @Param("teamId") UUID teamId, @Param("versionId") UUID versionId);

    /** Withdraws the version if it is still available. */
    @Modifying
    @Transactional
    @Query(
            value = "UPDATE team_item_version SET state = 'WITHDRAWN', title = NULL"
                    + " WHERE id = :versionId AND workspace_id = :workspaceId AND state = 'AVAILABLE'",
            nativeQuery = true)
    int withdraw(@Param("workspaceId") long workspaceId, @Param("versionId") UUID versionId);

    /** Deletes the notes of every version that the account submitted in the workspace. */
    @Modifying
    @Transactional
    @Query(
            value = "DELETE FROM team_context c USING team_item_version v"
                    + " WHERE c.version_id = v.id AND c.workspace_id = v.workspace_id"
                    + " AND v.workspace_id = :workspaceId AND v.submitted_by = :accountId",
            nativeQuery = true)
    int deleteNotesSubmittedBy(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    @WorkspaceAgnostic("Account erasure spans workspaces")
    @Query(value = "SELECT id FROM team_item_version WHERE submitted_by = :accountId", nativeQuery = true)
    List<UUID> findIdsSubmittedBy(@Param("accountId") long accountId);

    @Query(
            value = "SELECT id FROM team_item_version WHERE workspace_id = :workspaceId ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<UUID> lockWorkspace(@Param("workspaceId") long workspaceId);
}
