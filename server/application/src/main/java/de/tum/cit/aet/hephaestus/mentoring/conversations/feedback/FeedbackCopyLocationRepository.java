package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
interface FeedbackCopyLocationRepository extends Repository<FeedbackCopyLocation, Long> {

    /** What a copy says about its place outside Hephaestus. */
    interface Place {
        UUID getId();

        UUID getFeedbackId();

        /** A write that started, and that nothing proved posted or absent. */
        boolean getUncertain();

        /**
         * The provider's link to the copy, or else its reference. An edit that started and that no read proved names
         * the comment that it changes, whichever words that comment holds.
         */
        @Nullable
        String getLocator();

        /** A conversation copy with a known place in Slack that a receipt posted, or did not prove absent (#5447, #5440). */
        boolean getSettledAnswer();

        @Nullable
        String getSlackReply();

        @Nullable
        String getEarlier();
    }

    @Query(value = """
        SELECT c.id, COALESCE(NULLIF(btrim(cp.external_url), ''), NULLIF(btrim(cp.external_ref), ''),
            CASE WHEN cp.observed_marker IS NOT NULL OR (coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL AND coalesce(cp.posted_at,c.chat_posted_at) IS NULL AND coalesce(cp.readback,c.chat_readback) IS DISTINCT FROM 'ABSENT')
              THEN COALESCE(NULLIF(btrim(cp.edited_url), ''), NULLIF(btrim(cp.edited_ref), '')) END) AS locator,
          (c.kind = 'CHAT_TURN' AND coalesce(cp.readback,c.chat_readback) IS DISTINCT FROM 'ABSENT'
            AND (coalesce(cp.posted_at,c.chat_posted_at) IS NOT NULL OR coalesce(cp.last_error,c.chat_last_error) IS NOT NULL)
            AND c.chat_locator IS NOT NULL AND coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL) AS "settledAnswer",
          c.chat_locator AS "slackReply", c.chat_earlier AS earlier, c.feedback_id AS "feedbackId",
          (coalesce(cp.write_started_at,c.chat_write_started_at) IS NOT NULL AND coalesce(cp.posted_at,c.chat_posted_at) IS NULL AND coalesce(cp.readback,c.chat_readback) IS DISTINCT FROM 'ABSENT') AS uncertain
        FROM feedback_copy c LEFT JOIN LATERAL public.comment_receipts(c.workspace_id,ARRAY[c.id]) cp ON cp.owner_id=c.feedback_id WHERE c.workspace_id = :workspaceId AND c.id = ANY(CAST(:ids AS uuid[])) ORDER BY c.id
        """, nativeQuery = true)
    List<Place> places(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Query(value = """
        SELECT c.id FROM feedback_copy c
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[])) ORDER BY c.id
        """, nativeQuery = true)
    List<UUID> copyIds(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);

    /**
     * One row for each copy and each person: the developer, and everyone whom the feedback's copy record names. Locks
     * the feedback, and returns the copies whose places it kept: none of a copy that another delete took.
     */
    @Query(
            value = "SELECT kept FROM public.keep_feedback_copy_locations(:workspaceId, CAST(:ids AS uuid[]),"
                    + " CAST(:locators AS text[]), CAST(:recordedAt AS timestamptz)) kept",
            nativeQuery = true)
    List<UUID> keep(
            @Param("workspaceId") long workspaceId,
            @Param("ids") UUID[] ids,
            @Param("locators") String[] locators,
            @Param("recordedAt") Instant recordedAt);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @Query(value = """
        INSERT INTO feedback_copy_location(workspace_id, copy_id, person_account_id, locator)
        VALUES (:workspaceId, :question, :account, :locator)
        ON CONFLICT (workspace_id, copy_id, locator) WHERE recorded_at IS NULL DO NOTHING
        """, nativeQuery = true)
    void keepSlackAnswer(
            @Param("workspaceId") long workspaceId,
            @Param("account") long account,
            @Param("question") UUID question,
            @Param("locator") String locator);

    /** Deletes the places of a workspace that were recorded by {@code cutoff}, and returns how many. */
    @Transactional
    @Query(
            value = "SELECT public.delete_feedback_copy_locations(:workspaceId, CAST(:cutoff AS timestamptz))",
            nativeQuery = true)
    long deleteUntil(@Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff);

    /**
     * Deletes what a purged workspace holds of every person, by the closed rule {@code WORKSPACE_PURGE}. The purge must
     * be admitted in this transaction.
     *
     * @return how many rows it deleted
     */
    @Query(
            value = "SELECT public.person_row_sweep('WORKSPACE_PURGE', :workspaceId, CAST(NULL AS bigint),"
                    + " CAST(NULL AS timestamptz))",
            nativeQuery = true)
    int purgeWorkspace(@Param("workspaceId") long workspaceId);

    @WorkspaceAgnostic("Retention selects only the workspace ids of locations whose retention period has passed")
    @Query(
            value = "SELECT public.workspaces_with_expired_copy_locations(CAST(:cutoff AS timestamptz))",
            nativeQuery = true)
    List<Long> workspacesWithExpired(@Param("cutoff") Instant cutoff);
}
