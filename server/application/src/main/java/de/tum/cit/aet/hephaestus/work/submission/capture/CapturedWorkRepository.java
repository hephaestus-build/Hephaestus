package de.tum.cit.aet.hephaestus.work.submission.capture;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/**
 * The boards of a workspace, and the versions that one member sent. The owner row policy of a version shows a transaction
 * only the rows of the account that it binds, and each statement on versions names the account too.
 */
interface CapturedWorkRepository extends Repository<CapturedWork, Long> {

    record StoredCapture(
            UUID versionId,
            long workId,
            String kind,
            UUID sourceKey,
            int sequence,
            @Nullable String title,
            String contentSha256,
            String extent,
            Instant capturedAt,
            Instant expiresAt,
            boolean available) {}

    /** Two captures of one source at once make one row: the second waits for the first and then inserts nothing. */
    @Modifying
    @NativeQuery("""
            INSERT INTO captured_work (workspace_id, kind, source_key, created_at)
            VALUES (:workspaceId, :kind, :sourceKey, clock_timestamp())
            ON CONFLICT ON CONSTRAINT uk_captured_work_source DO NOTHING
            """)
    int insertWork(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("sourceKey") UUID sourceKey);

    /** The board, locked until the caller's transaction ends. Empty when its expiry deleted it just now. */
    @NativeQuery("""
            SELECT id FROM captured_work
            WHERE workspace_id = :workspaceId AND kind = :kind AND source_key = :sourceKey
            FOR UPDATE
            """)
    Optional<Long> lockWork(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("sourceKey") UUID sourceKey);

    @NativeQuery("""
            SELECT v.id, v.work_id, w.kind, w.source_key, v.sequence_number, v.title, v.content_sha256, v.extent,
                   v.captured_at, v.expires_at, v.expires_at > clock_timestamp()
            FROM captured_version v JOIN captured_work w ON w.id = v.work_id AND w.workspace_id = v.workspace_id
            WHERE v.workspace_id = :workspaceId AND v.account_id = :accountId AND v.request_key = :requestKey
            """)
    Optional<StoredCapture> findByRequestKey(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("requestKey") UUID requestKey);

    @NativeQuery("""
            SELECT v.id, v.work_id, w.kind, w.source_key, v.sequence_number, v.title, v.content_sha256, v.extent,
                   v.captured_at, v.expires_at, v.expires_at > clock_timestamp()
            FROM captured_version v JOIN captured_work w ON w.id = v.work_id AND w.workspace_id = v.workspace_id
            WHERE v.workspace_id = :workspaceId AND v.account_id = :accountId AND v.work_id = :workId
            ORDER BY v.sequence_number DESC LIMIT 1
            """)
    Optional<StoredCapture> findNewest(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("workId") long workId);

    @NativeQuery("""
            SELECT v.id, v.work_id, w.kind, w.source_key, v.sequence_number, v.title, v.content_sha256, v.extent,
                   v.captured_at, v.expires_at, v.expires_at > clock_timestamp()
            FROM captured_version v JOIN captured_work w ON w.id = v.work_id AND w.workspace_id = v.workspace_id
            WHERE v.workspace_id = :workspaceId AND v.account_id = :accountId AND v.id = :versionId
              AND v.expires_at > clock_timestamp()
            """)
    Optional<StoredCapture> findAvailable(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("versionId") UUID versionId);

    /** Retained evidence needs the expiry, never the sender's title, board key or document. */
    @NativeQuery("""
            SELECT expires_at FROM captured_version
            WHERE workspace_id = :workspaceId AND account_id = :accountId
              AND work_id = :workId AND id = :versionId AND expires_at > clock_timestamp()
            """)
    Optional<Instant> findExpiry(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("workId") long workId,
            @Param("versionId") UUID versionId);

    @NativeQuery("""
            SELECT id FROM captured_work
            WHERE workspace_id = :workspaceId AND kind = :kind AND source_key = :sourceKey
            """)
    Optional<Long> findWork(
            @Param("workspaceId") long workspaceId, @Param("kind") String kind, @Param("sourceKey") UUID sourceKey);

    /** Empty also for a board of another workspace. */
    @NativeQuery("SELECT id FROM captured_work WHERE workspace_id = :workspaceId AND id = :workId FOR KEY SHARE")
    Optional<Long> hold(@Param("workspaceId") long workspaceId, @Param("workId") long workId);

    @NativeQuery(
            "SELECT id FROM captured_work WHERE workspace_id = :workspaceId AND id = :workId FOR KEY SHARE SKIP LOCKED")
    Optional<Long> tryHold(@Param("workspaceId") long workspaceId, @Param("workId") long workId);

    /** The bytes of the version, and what reads them. */
    interface Document {
        byte[] getContent();

        String getNormalizerId();

        int getNormalizerVersion();

        String getExtent();

        Instant getCapturedAt();
    }

    @NativeQuery("""
            SELECT content AS "content", normalizer_id AS "normalizerId", normalizer_version AS "normalizerVersion",
                   extent AS "extent", captured_at AS "capturedAt"
            FROM captured_version
            WHERE workspace_id = :workspaceId AND account_id = :accountId AND id = :versionId
              AND expires_at > clock_timestamp()
            """)
    Optional<Document> findDocument(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("versionId") UUID versionId);

    /**
     * Deletes every version of the board that the account sent. The order of its locks is that of a workspace purge, which locks by id too.
     */
    @Modifying
    @NativeQuery("""
            WITH mine AS MATERIALIZED (
                SELECT v.id FROM captured_version v
                WHERE v.workspace_id = :workspaceId AND v.account_id = :accountId AND v.work_id = :workId
                ORDER BY v.id
                FOR UPDATE
            )
            DELETE FROM captured_version v USING mine
            WHERE v.id = mine.id AND v.workspace_id = :workspaceId AND v.account_id = :accountId
            """)
    int deleteVersions(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("workId") long workId);

    @SuppressWarnings("ArrayRecordComponent") // The parameters of one insert, never compared.
    record NewCapture(
            UUID id,
            long workspaceId,
            long accountId,
            long workId,
            int sequence,
            UUID requestKey,
            @Nullable String title,
            byte[] content,
            String contentSha256,
            String normalizerId,
            int normalizerVersion,
            String extent,
            int retentionDays) {}

    record Times(Instant capturedAt, Instant expiresAt) {}

    /** Empty when another capture of the account took the request key while this one ran. */
    @NativeQuery("""
            INSERT INTO captured_version (id, workspace_id, account_id, work_id, sequence_number, request_key, title,
                content, content_sha256, normalizer_id, normalizer_version, extent, captured_at, expires_at)
            SELECT :#{#row.id()}, :#{#row.workspaceId()}, :#{#row.accountId()}, :#{#row.workId()}, :#{#row.sequence()},
                :#{#row.requestKey()}, CAST(:#{#row.title()} AS varchar), :#{#row.content()}, :#{#row.contentSha256()},
                :#{#row.normalizerId()}, :#{#row.normalizerVersion()}, :#{#row.extent()}, now.at,
                now.at + make_interval(days => :#{#row.retentionDays()})
            FROM (SELECT clock_timestamp() AS at) now
            ON CONFLICT ON CONSTRAINT uk_captured_version_request DO NOTHING
            RETURNING captured_at, expires_at
            """)
    Optional<Times> insertVersion(@Param("row") NewCapture row);
}
