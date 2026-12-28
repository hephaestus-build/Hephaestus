package de.tum.cit.aet.hephaestus.work.submission.capture;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedVersionFacts.Fact;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Captured versions for the jobs and reads that bind no single member. {@link CapturedWorkRepository} holds what one
 * member does with their own work.
 */
public interface CapturedVersionRepository extends Repository<CapturedVersion, UUID> {

    @NativeQuery("""
            SELECT f.work_id, f.kind, f.account_id, f.version_id, f.sequence_number, f.available
            FROM public.captured_version_facts(:workspaceId, CAST(:works AS bigint[]), CAST(NULL AS uuid[]), 'NONE') f
            """)
    List<Fact> factsOfWorks(@Param("workspaceId") long workspaceId, @Param("works") Long[] works);

    @NativeQuery("""
            SELECT f.work_id, f.kind, f.account_id, f.version_id, f.sequence_number, f.available
            FROM public.captured_version_facts(
                :workspaceId, CAST(NULL AS bigint[]), CAST(:versions AS uuid[]), CAST(:lock AS text)) f
            """)
    List<Fact> factsOfVersions(
            @Param("workspaceId") long workspaceId, @Param("versions") UUID[] versions, @Param("lock") String lock);

    @NativeQuery("""
            SELECT f.work_id, f.kind, f.account_id, f.version_id, f.sequence_number, f.available
            FROM public.captured_version_facts(
                :workspaceId, CAST(NULL AS bigint[]), CAST(NULL AS uuid[]), 'UPDATE') f
            """)
    List<Fact> lockWorkspace(@Param("workspaceId") long workspaceId);

    /**
     * Deletes one bounded batch of the versions past their expiry date, each board with its last version, and returns
     * how many versions went. It skips a version that another transaction holds.
     */
    @WorkspaceAgnostic("Expiry deletes the due versions of every workspace")
    @Transactional(timeout = 30)
    @NativeQuery("""
            SELECT public.person_row_sweep(
                'EXPIRED_CAPTURES', CAST(NULL AS bigint), CAST(NULL AS bigint), clock_timestamp())
            """)
    int deleteDue();

    /**
     * The versions that the account holds, without their content, oldest first. One past its expiry date is not
     * available and stays until the next sweep. The caller binds the owner.
     */
    @WorkspaceAgnostic("The export, the storage limit and the deletion of the account's own work span workspaces")
    @NativeQuery("""
            SELECT v.workspace_id, v.work_id, w.source_key, v.id, w.kind, v.title, v.extent, v.captured_at,
                   v.expires_at, v.expires_at > clock_timestamp(), octet_length(v.content)
            FROM captured_version v
            JOIN captured_work w ON w.id = v.work_id AND w.workspace_id = v.workspace_id
            WHERE v.account_id = :accountId
            ORDER BY v.captured_at, v.id
            """)
    List<Held> findHeldBy(@Param("accountId") long accountId);

    record Held(
            long workspaceId,
            long workId,
            UUID sourceKey,
            UUID versionId,
            String kind,
            @Nullable String title,
            String extent,
            Instant capturedAt,
            Instant expiresAt,
            boolean available,
            int contentBytes) {}

    /** The bytes of one version of the account while it is available. The caller binds the owner. */
    @NativeQuery("""
            SELECT v.content FROM captured_version v
            WHERE v.workspace_id = :workspaceId AND v.account_id = :accountId AND v.id = :versionId
              AND v.expires_at > clock_timestamp()
            """)
    Optional<byte[]> findContent(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("versionId") UUID versionId);
}
