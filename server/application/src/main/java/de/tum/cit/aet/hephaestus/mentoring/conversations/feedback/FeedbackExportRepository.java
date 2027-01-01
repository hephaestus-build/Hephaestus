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
        SELECT w.slug AS workspace, f.id AS findingId, c.id AS checkId, p.place AS place,
               p.delivered_at AS deliveredAt, p.took_back AS withdrawn
        FROM public.person_plan_rows('feedback_plan') own(row)
        CROSS JOIN LATERAL jsonb_to_record(own.row) AS p(
            workspace_id bigint, item_id bigint, account_id bigint, problem_id uuid, finding_id uuid,
            place text, state text, receipt text, delivered_at timestamptz, took_back boolean)
        JOIN public.workspace_directory w ON w.id=p.workspace_id
        JOIN finding f ON f.workspace_id=p.workspace_id AND f.id=p.finding_id AND f.problem_id=p.problem_id
        JOIN review_check c ON c.workspace_id=p.workspace_id AND c.id=f.check_id AND c.item_id=p.item_id
        WHERE p.account_id=:accountId AND c.about_account_id=:accountId
          AND p.state='SAID' AND p.receipt IS NOT NULL AND p.delivered_at IS NOT NULL
        ORDER BY p.delivered_at, f.id, p.place
        """, nativeQuery = true)
    List<Received> findReceived(@Param("accountId") long accountId);

    /**
     * Every response to feedback addressed to the account, oldest first. Only the person a feedback addresses can
     * respond to it, so these are the account's own words.
     */
    @WorkspaceAgnostic("The self-service export reads the account's own feedback in every workspace")
    @Query(value = """
        SELECT w.slug AS workspace, r.feedback_id AS findingId, r.resolution AS resolution,
          r.usefulness AS usefulness, r.comment AS comment, r.admins_may_read AS adminsMayRead,
          r.created_at AS createdAt
        FROM feedback_response r
        JOIN finding f ON f.id=r.feedback_id AND f.workspace_id=r.workspace_id
        JOIN review_check c ON c.id=f.check_id AND c.workspace_id=r.workspace_id
        JOIN public.workspace_directory w ON w.id=r.workspace_id
        WHERE c.about_account_id=:accountId
        ORDER BY r.created_at, r.id::text
        """, nativeQuery = true)
    List<Response> findResponses(@Param("accountId") long accountId);

    interface Received {
        String getWorkspace();

        UUID getFindingId();

        UUID getCheckId();

        String getPlace();

        Instant getDeliveredAt();

        boolean getWithdrawn();
    }

    interface Response {
        String getWorkspace();

        UUID getFindingId();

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
