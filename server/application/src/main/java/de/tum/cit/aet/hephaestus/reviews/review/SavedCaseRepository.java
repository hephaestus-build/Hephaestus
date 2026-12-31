package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.context.CalibrationCapture;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** Saved cases. All reads bind the caller and workspace in addition to the account policy. */
interface SavedCaseRepository extends Repository<CalibrationCapture, UUID> {
    /** The columns of {@link CaptureRow}, in its order. */
    String CAPTURE = " c.id,c.workspace_id,c.account_id,c.item_id,c.item_version,c.captured_at,c.expires_at,c.digest,"
            + "CAST(c.dependencies AS text) AS dependencies ";

    record CaptureRow(
            UUID id,
            long workspaceId,
            long accountId,
            long itemId,
            String itemVersion,
            Instant capturedAt,
            Instant expiresAt,
            String digest,
            String dependencies) {}

    record Details(
            @Nullable String note,
            @Nullable Instant noteEditedAt,
            @Nullable String expectedOutcome,
            @Nullable Instant expectedAt) {}

    /** A capture with the owner's annotations. */
    record ListedRow(
            UUID id,
            long workspaceId,
            long accountId,
            long itemId,
            String itemVersion,
            Instant capturedAt,
            Instant expiresAt,
            String digest,
            String dependencies,
            @Nullable String note,
            @Nullable Instant noteEditedAt,
            @Nullable String expectedOutcome,
            @Nullable Instant expectedAt) {
        Details details() {
            return new Details(note, noteEditedAt, expectedOutcome, expectedAt);
        }

        CaptureRow capture() {
            return new CaptureRow(
                    id, workspaceId, accountId, itemId, itemVersion, capturedAt, expiresAt, digest, dependencies);
        }
    }

    record Owner(long workspaceId, long accountId) {}

    /** Names every owner of a case and nothing of the case. The caller binds each owner before it reads more. */
    @NativeQuery("SELECT workspace_id,account_id FROM public.calibration_owners()")
    List<Owner> findOwners();

    @Modifying
    @NativeQuery("""
            INSERT INTO calibration_capture(id,workspace_id,account_id,item_id,item_version,captured_at,expires_at,digest,dependencies,note,note_edited_at)
            VALUES(:#{#row.id()},:#{#row.workspaceId()},:#{#row.accountId()},:#{#row.itemId()},:#{#row.itemVersion()},
              :#{#row.capturedAt()},:#{#row.expiresAt()},:#{#row.digest()},CAST(:#{#row.dependencies()} AS jsonb),
              CAST(:note AS varchar),CASE WHEN CAST(:note AS varchar) IS NOT NULL THEN clock_timestamp() END)
            """)
    int insertCapture(@Param("row") CaptureRow row, @Param("note") @Nullable String note);

    @Modifying
    @NativeQuery("""
            UPDATE calibration_capture SET note=CAST(:note AS varchar),note_edited_at=clock_timestamp()
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    int updateNote(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("id") UUID id,
            @Param("note") @Nullable String note);

    @Modifying
    @NativeQuery("""
            UPDATE calibration_capture
            SET expected_outcome=CAST(:outcome AS varchar),
                expected_at=CASE WHEN CAST(:outcome AS varchar) IS NOT NULL THEN clock_timestamp() END
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
              AND expected_outcome IS DISTINCT FROM CAST(:outcome AS varchar)
            """)
    int updateExpected(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("id") UUID id,
            @Param("outcome") @Nullable String outcome);

    @Modifying
    @NativeQuery(
            "UPDATE calibration_capture SET runtime_case=CAST(:data AS jsonb) WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id AND runtime_case IS NULL")
    int attach(long workspaceId, long accountId, UUID id, String data);

    @NativeQuery(
            "SELECT CAST(runtime_case AS text) FROM calibration_capture WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id")
    Optional<String> material(long workspaceId, long accountId, UUID id);

    @NativeQuery(
            "SELECT expected_outcome FROM calibration_capture WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id AND expected_at=:at")
    Optional<String> expected(long workspaceId, long accountId, UUID id, Instant at);

    @NativeQuery(
            "SELECT expected_outcome FROM calibration_capture WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id")
    Optional<String> currentExpected(long workspaceId, long accountId, UUID id);

    String DETAILS = " c.note,c.note_edited_at,c.expected_outcome,c.expected_at ";

    @NativeQuery("SELECT" + DETAILS + """
            FROM calibration_capture c
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    Optional<Details> findDetails(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    @NativeQuery("SELECT" + CAPTURE + "," + DETAILS + """
            FROM calibration_capture c
            WHERE c.workspace_id=:workspaceId AND c.account_id=:accountId AND (CAST(:cursorId AS uuid) IS NULL
              OR (c.captured_at,c.id)<(CAST(:cursorAt AS timestamptz),CAST(:cursorId AS uuid)))
            ORDER BY c.captured_at DESC,c.id DESC LIMIT :limit
            """)
    List<ListedRow> findPage(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("cursorAt") @Nullable Instant cursorAt,
            @Param("cursorId") @Nullable UUID cursorId,
            @Param("limit") int limit);

    @NativeQuery("""
            SELECT EXISTS(SELECT 1 FROM calibration_capture
              WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
              AND (expires_at<=:now OR captured_at<=:cutoff))
            """)
    boolean existsExpired(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("id") UUID id,
            @Param("now") Instant now,
            @Param("cutoff") Instant cutoff);

    /** Locks the trials that the deletion of the capture detaches, in ID order. */
    @NativeQuery("""
            SELECT r.id FROM review r
            WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:accountId AND r.saved_case_id=:captureId
            ORDER BY r.id FOR UPDATE OF r
            """)
    List<UUID> lockTrials(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @Modifying
    @NativeQuery("""
            DELETE FROM calibration_capture WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    int deleteCapture(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    @NativeQuery("""
            SELECT id FROM calibration_capture WHERE workspace_id=:workspaceId AND account_id=:accountId ORDER BY id
            """)
    List<UUID> findCaptureIds(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /** The calibration sessions of the owner, in ID order. Those of no case are in the list only if asked. */
    @NativeQuery("""
            SELECT id FROM calibration_session
            WHERE workspace_id=:workspaceId AND account_id=:accountId
              AND (CAST(:includeUnbound AS boolean) OR case_id IS NOT NULL)
            ORDER BY id
            """)
    List<UUID> findSessionIds(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("includeUnbound") boolean includeUnbound);

    @NativeQuery("""
            SELECT id FROM calibration_session
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND case_id=:captureId
            ORDER BY id
            """)
    List<UUID> findSessionIdsOfCase(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @NativeQuery("""
            SELECT EXISTS(SELECT 1 FROM calibration_session
              WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id)
            """)
    boolean existsSession(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    /** This projection is also the execution boundary. It never selects the note or expected answer. */
    @NativeQuery("SELECT" + CAPTURE + """
            FROM calibration_capture c
            WHERE c.workspace_id=:workspaceId AND c.account_id=:accountId AND c.id=:id
            """)
    Optional<CaptureRow> findCapture(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);
}
