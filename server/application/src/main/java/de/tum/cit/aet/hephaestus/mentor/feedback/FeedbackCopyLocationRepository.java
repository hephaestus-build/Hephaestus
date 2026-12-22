package de.tum.cit.aet.hephaestus.mentor.feedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

interface FeedbackCopyLocationRepository extends Repository<FeedbackCopyLocation, Long> {

    /** What a copy says about its place outside Hephaestus. */
    interface Place {
        UUID getId();

        /**
         * The provider's link to the copy, or else its reference. An edit that started and that no read proved names
         * the comment that it changes, whichever words that comment holds.
         */
        @Nullable
        String getLocator();

        /** A conversation copy that a receipt posted, or settled without proving it absent (#5447, #5440). */
        boolean getSettledAnswer();

        @Nullable
        UUID getTurn();

        @Nullable
        Instant getClaimedAt();
    }

    @Query(value = """
        SELECT c.id, COALESCE(NULLIF(btrim(c.external_url), ''), NULLIF(btrim(c.external_ref), ''),
            CASE WHEN c.write_started_at IS NOT NULL AND c.posted_at IS NULL AND c.readback IS DISTINCT FROM 'ABSENT'
              THEN COALESCE(NULLIF(btrim(c.edited_url), ''), NULLIF(btrim(c.edited_ref), '')) END) AS locator,
          (c.kind = 'CHAT_TURN' AND c.readback IS DISTINCT FROM 'ABSENT'
            AND (c.posted_at IS NOT NULL OR c.last_error IS NOT NULL)
            AND c.conversation_turn_id IS NOT NULL AND c.write_started_at IS NOT NULL) AS "settledAnswer",
          c.conversation_turn_id AS turn, c.write_started_at AS "claimedAt"
        FROM feedback_copy c WHERE c.workspace_id = :workspaceId AND c.id = ANY(CAST(:ids AS uuid[])) ORDER BY c.id
        """, nativeQuery = true)
    List<Place> places(@Param("workspaceId") long workspaceId, @Param("ids") UUID[] ids);

    @Query(value = """
        SELECT c.id FROM feedback_copy c
        WHERE c.workspace_id = :workspaceId AND c.feedback_id = ANY(CAST(:feedbackIds AS uuid[])) ORDER BY c.id
        """, nativeQuery = true)
    List<UUID> copyIds(@Param("workspaceId") long workspaceId, @Param("feedbackIds") UUID[] feedbackIds);

    /** One row for each copy and each person: the developer, and everyone whom the feedback's copy record names. */
    @Query(
            value = "SELECT public.keep_feedback_copy_locations(:workspaceId, CAST(:ids AS uuid[]),"
                    + " CAST(:locators AS text[]), CAST(:recordedAt AS timestamptz))",
            nativeQuery = true)
    long keep(
            @Param("workspaceId") long workspaceId,
            @Param("ids") UUID[] ids,
            @Param("locators") String[] locators,
            @Param("recordedAt") Instant recordedAt);

    /** Deletes the places of a workspace that were recorded by {@code cutoff}, and returns how many. */
    @Transactional
    @Query(
            value = "SELECT public.delete_feedback_copy_locations(:workspaceId, CAST(:cutoff AS timestamptz))",
            nativeQuery = true)
    long deleteUntil(@Param("workspaceId") long workspaceId, @Param("cutoff") Instant cutoff);

    /** Every place of a workspace, for its purge. */
    @Query(
            value = "SELECT public.delete_feedback_copy_locations(:workspaceId, CAST('infinity' AS timestamptz))",
            nativeQuery = true)
    long deleteWorkspace(@Param("workspaceId") long workspaceId);

    /** Moves the places of an unclaimed account to the account that claimed it. */
    @WorkspaceAgnostic("A person's account is absorbed in every workspace at once")
    @Query(value = "SELECT public.absorb_feedback_copy_locations(:unclaimed, :claimed)", nativeQuery = true)
    long absorb(@Param("claimed") long claimedAccountId, @Param("unclaimed") long unclaimedAccountId);

    @WorkspaceAgnostic("Retention selects only the workspace ids of locations whose retention period has passed")
    @Query(
            value = "SELECT public.workspaces_with_expired_copy_locations(CAST(:cutoff AS timestamptz))",
            nativeQuery = true)
    List<Long> workspacesWithExpired(@Param("cutoff") Instant cutoff);
}
