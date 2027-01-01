package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.context.EvaluationCase;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Saved cases. All reads bind the caller and workspace in addition to the account policy. */
@Transactional(readOnly = true)
interface SavedCaseRepository extends Repository<EvaluationCase, UUID> {
    /** The columns of {@link CaseRow}, in its order. */
    String CAPTURE = """
             c.id,c.workspace_id,c.account_id,c.item_id,c.item_version,c.captured_at,
             GREATEST(c.captured_at,(SELECT max(coalesce(r.completed_at,statement_timestamp())) FROM review r
                 WHERE r.workspace_id=c.workspace_id AND r.requested_by_id=c.account_id AND r.saved_case_id=c.id))
                 AS last_activity,CAST(c.dependencies AS text) AS dependencies
            """;

    record CaseRow(
            UUID id,
            long workspaceId,
            long accountId,
            long itemId,
            String itemVersion,
            Instant capturedAt,
            Instant lastActivity,
            String dependencies) {}

    record Details(@Nullable String note, @Nullable Instant noteEditedAt) {}

    /** A case with the owner's annotations. */
    record ListedRow(
            UUID id,
            long workspaceId,
            long accountId,
            long itemId,
            String itemVersion,
            Instant capturedAt,
            Instant lastActivity,
            String dependencies,
            @Nullable String note,
            @Nullable Instant noteEditedAt) {
        Details details() {
            return new Details(note, noteEditedAt);
        }

        CaseRow savedCase() {
            return new CaseRow(id, workspaceId, accountId, itemId, itemVersion, capturedAt, lastActivity, dependencies);
        }
    }

    record Owner(long workspaceId, long accountId) {}

    /** Names every owner of a case and nothing of the case. The caller binds each owner before it reads more. */
    @NativeQuery("SELECT workspace_id,account_id FROM public.evaluation_owners()")
    List<Owner> findOwners();

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO evaluation_case(id,workspace_id,account_id,item_id,item_version,captured_at,dependencies,note,note_edited_at)
            VALUES(:#{#row.id()},:#{#row.workspaceId()},:#{#row.accountId()},:#{#row.itemId()},:#{#row.itemVersion()},
              :#{#row.capturedAt()},CAST(:#{#row.dependencies()} AS jsonb),
              CAST(:note AS varchar),CASE WHEN CAST(:note AS varchar) IS NOT NULL THEN clock_timestamp() END)
            """)
    int insertCase(@Param("row") CaseRow row, @Param("note") @Nullable String note);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            UPDATE evaluation_case SET note=CAST(:note AS varchar),note_edited_at=clock_timestamp()
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    int updateNote(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("id") UUID id,
            @Param("note") @Nullable String note);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery(
            "UPDATE evaluation_case SET runtime_case=CAST(:data AS jsonb) WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id AND runtime_case IS NULL")
    int attach(long workspaceId, long accountId, UUID id, String data);

    @NativeQuery(
            "SELECT CAST(runtime_case AS text) FROM evaluation_case WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id")
    Optional<String> material(long workspaceId, long accountId, UUID id);

    @NativeQuery("""
            SELECT note FROM evaluation_case
             WHERE workspace_id=:workspaceId AND account_id=:accountId AND note IS NOT NULL
            """)
    List<String> notes(long workspaceId, long accountId);

    String DETAILS = " c.note,c.note_edited_at ";

    @NativeQuery("SELECT" + DETAILS + """
            FROM evaluation_case c
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    Optional<Details> findDetails(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    @NativeQuery("SELECT" + CAPTURE + "," + DETAILS + """
            FROM evaluation_case c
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

    /** Locks the trials that the deletion of the case detaches, in ID order. */
    @NativeQuery("""
            SELECT r.id FROM review r
            WHERE r.workspace_id=:workspaceId AND r.requested_by_id=:accountId AND r.saved_case_id=:captureId
            ORDER BY r.id FOR UPDATE OF r
            """)
    List<UUID> lockTrials(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            DELETE FROM evaluation_case WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id
            """)
    int deleteCase(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    @NativeQuery("""
            SELECT id FROM evaluation_case WHERE workspace_id=:workspaceId AND account_id=:accountId ORDER BY id
            """)
    List<UUID> findCaptureIds(@Param("workspaceId") long workspaceId, @Param("accountId") long accountId);

    /** The workflow conversations of the owner, in ID order. Those of no case are in the list only if asked. */
    @NativeQuery("""
            SELECT id FROM workflow_conversation
            WHERE workspace_id=:workspaceId AND account_id=:accountId
              AND (CAST(:includeUnbound AS boolean) OR case_id IS NOT NULL)
            ORDER BY id
            """)
    List<UUID> findConversationIds(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("includeUnbound") boolean includeUnbound);

    @NativeQuery("""
            SELECT id FROM workflow_conversation
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND case_id=:captureId
            ORDER BY id
            """)
    List<UUID> findConversationIdsOfCase(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @NativeQuery("""
            SELECT EXISTS(SELECT 1 FROM workflow_conversation
              WHERE workspace_id=:workspaceId AND account_id=:accountId AND id=:id)
            """)
    boolean existsSession(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);

    /** This projection is also the execution boundary. It never selects the note. */
    @NativeQuery("SELECT" + CAPTURE + """
            FROM evaluation_case c
            WHERE c.workspace_id=:workspaceId AND c.account_id=:accountId AND c.id=:id
            """)
    Optional<CaseRow> findCase(
            @Param("workspaceId") long workspaceId, @Param("accountId") long accountId, @Param("id") UUID id);
}
