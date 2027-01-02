package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponse;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** The feedback an account received and its responses, in every workspace, for its self-service export. */
@Transactional(readOnly = true)
public interface FeedbackExportRepository extends Repository<FeedbackResponse, UUID> {
    @WorkspaceAgnostic("The bound account's own confirmed deliveries")
    @Query(value = """
        SELECT w.slug AS workspace, p.finding_version_id AS findingId, p.place AS place,
               p.delivered_at AS deliveredAt, p.took_back AS withdrawn
        FROM public.person_plan_rows('feedback_delivery') own(row)
        CROSS JOIN LATERAL jsonb_to_record(own.row) AS p(
            workspace_id bigint, account_id bigint, finding_version_id uuid, place text, state text, receipt text,
            delivered_at timestamptz, took_back boolean)
        JOIN public.workspace_directory w ON w.id=p.workspace_id
        WHERE p.account_id=:accountId AND p.finding_version_id IS NOT NULL
          AND p.state='SAID' AND p.receipt IS NOT NULL AND p.delivered_at IS NOT NULL
        ORDER BY p.delivered_at, p.finding_version_id, p.place
        """, nativeQuery = true)
    List<Received> findReceived(@Param("accountId") long accountId);

    /**
     * Every response of the account, oldest first. An answer to a comment names each Finding that the comment explains.
     * An answer to feedback on the practice page names that feedback and no Finding. The plans come from the function
     * because their policies want one bound workspace, and an export has none.
     */
    @WorkspaceAgnostic("The self-service export reads the account's own feedback in every workspace")
    @Query(value = """
        WITH planned AS MATERIALIZED (
          SELECT p.* FROM public.person_plan_rows('feedback_delivery') own(row)
          CROSS JOIN LATERAL jsonb_to_record(own.row) AS p(
              workspace_id bigint, item_id bigint, account_id bigint, finding_version_id uuid, place text, receipt text,
              found_at timestamptz)
          WHERE p.account_id=:accountId AND p.place='WORK'),
        sent AS MATERIALIZED (
          SELECT s.* FROM public.person_plan_rows('send_intent') own(row)
          CROSS JOIN LATERAL jsonb_to_record(own.row) AS s(
              workspace_id bigint, item_id bigint, intent_key text, receipt text))
        SELECT w.slug AS workspace, r.recurring_feedback_id AS recurringFeedbackId,
          ARRAY(SELECT r.finding_version_id WHERE r.finding_version_id IS NOT NULL
                UNION
                SELECT p.finding_version_id FROM sent s
                JOIN planned p ON p.workspace_id=s.workspace_id AND p.item_id=s.item_id AND p.receipt=s.receipt
                WHERE s.workspace_id=r.workspace_id AND s.intent_key=r.comment_key AND r.created_at>=p.found_at
                ORDER BY 1) AS findingIds, r.resolution AS resolution,
          r.usefulness AS usefulness, r.comment AS comment, r.admins_may_read AS adminsMayRead,
          r.created_at AS createdAt
        FROM feedback_response r
        JOIN public.workspace_directory w ON w.id=r.workspace_id
        WHERE r.account_id=:accountId
        ORDER BY r.created_at, r.id::text
        """, nativeQuery = true)
    List<Response> findResponses(@Param("accountId") long accountId);

    interface Received {
        String getWorkspace();

        UUID getFindingId();

        String getPlace();

        Instant getDeliveredAt();

        boolean getWithdrawn();
    }

    interface Response {
        String getWorkspace();

        @Nullable
        UUID getRecurringFeedbackId();

        UUID[] getFindingIds();

        @Nullable
        String getResolution();

        @Nullable
        String getUsefulness();

        @Nullable
        String getComment();

        boolean getAdminsMayRead();

        Instant getCreatedAt();
    }
}
