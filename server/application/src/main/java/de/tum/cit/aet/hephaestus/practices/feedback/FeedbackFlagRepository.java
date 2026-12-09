package de.tum.cit.aet.hephaestus.practices.feedback;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

public interface FeedbackFlagRepository extends Repository<FeedbackFlag, UUID> {
    /** The active flag on each of these feedback pieces, one row per named reader, in one read for a page. */
    @Query(value = """
        SELECT fg.feedback_id, fg.created_at, fg.note, fg.reader_count, fr.account_id
        FROM feedback_flag fg
        LEFT JOIN feedback_flag_reader fr ON fr.workspace_id=fg.workspace_id AND fr.flag_id=fg.id
        WHERE fg.workspace_id=:workspaceId AND fg.feedback_id IN (:feedbackIds) AND fg.withdrawn_at IS NULL
        ORDER BY fg.feedback_id, fr.account_id
        """, nativeQuery = true)
    List<ActiveFlagReader> findActiveReaders(long workspaceId, Collection<UUID> feedbackIds);

    record ActiveFlagReader(
            UUID feedbackId,
            Instant flaggedAt,
            @Nullable String note,
            int readerCount,
            @Nullable Long accountId) {}

    @Modifying
    @Query(value = """
        INSERT INTO feedback_flag(id,workspace_id,feedback_id,note,created_at,reader_count)
        VALUES(:id,:workspaceId,:feedbackId,:note,:at,:readerCount)
        """, nativeQuery = true)
    void insertFlag(long workspaceId, UUID id, UUID feedbackId, Instant at, @Nullable String note, int readerCount);

    @Modifying
    @Query(value = """
        INSERT INTO feedback_flag_reader(flag_id,workspace_id,account_id)
        SELECT :flagId,:workspaceId,reader_id FROM unnest(CAST(:readerIds AS bigint[])) AS reader(reader_id)
        """, nativeQuery = true)
    void insertReaders(long workspaceId, UUID flagId, String readerIds);

    @Query(value = """
        WITH withdrawn AS (
            UPDATE feedback_flag SET withdrawn_at=:at,note=NULL
            WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId AND withdrawn_at IS NULL
            RETURNING id
        )
        SELECT id FROM withdrawn
        """, nativeQuery = true)
    Optional<UUID> withdraw(long workspaceId, UUID feedbackId, Instant at);

    @Query(value = """
        SELECT id FROM feedback_flag WHERE workspace_id=:workspaceId AND feedback_id=:feedbackId
          AND withdrawn_at IS NOT NULL
        ORDER BY withdrawn_at DESC,id DESC LIMIT 1
        """, nativeQuery = true)
    Optional<UUID> lastWithdrawal(long workspaceId, UUID feedbackId);

    @Modifying
    @Query(value = """
        UPDATE feedback_flag SET withdrawn_at=:at,note=NULL
        WHERE workspace_id=:workspaceId AND id=:flagId AND withdrawn_at IS NULL
        """, nativeQuery = true)
    void replayWithdrawal(long workspaceId, UUID flagId, Instant at);

    @Query(
            value = "SELECT DISTINCT b.result_id,b.problem_id " + FlagCorrections.VISIBLE_BASIS
                    + " AND b.workspace_id=:workspaceId AND b.result_id IN (:resultIds)",
            nativeQuery = true)
    List<FlagCorrections.CorrectionScope> findCorrectionScopes(
            long workspaceId, long readerAccountId, Collection<UUID> resultIds);

    @Query(
            value = "SELECT b.result_id,b.problem_id,max(fg.created_at) " + FlagCorrections.VISIBLE_BASIS
                    + " AND b.workspace_id=:workspaceId AND b.result_id IN (:resultIds) GROUP BY"
                    + " b.result_id,b.problem_id",
            nativeQuery = true)
    List<FlagTime> findLatestReaderFlagTimes(long workspaceId, long readerAccountId, Collection<UUID> resultIds);

    record FlagTime(UUID resultId, @Nullable UUID problemId, Instant flaggedAt) {}

    @Query(
            value = """
                    SELECT DISTINCT CASE WHEN f.destination='ON_WORK' THEN f.id END, f.destination, fg.note,
                        fg.created_at AS flagged_at, fg.id
                    """ + FlagCorrections.VISIBLE_BASIS
                    + " AND b.workspace_id=:workspaceId AND b.result_id=:resultId ORDER BY flagged_at,fg.id",
            nativeQuery = true)
    List<FlagDetail> findFlags(long workspaceId, long readerAccountId, UUID resultId);

    record FlagDetail(
            @Nullable UUID feedbackId,
            String destination,
            @Nullable String note,
            Instant flaggedAt,
            UUID id) {}
}
