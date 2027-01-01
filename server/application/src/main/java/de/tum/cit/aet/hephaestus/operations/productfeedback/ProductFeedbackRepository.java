package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/** Only ReportDeletion can delete a report. A repository delete would leave its drafts behind. */
@Transactional(readOnly = true)
interface ProductFeedbackRepository extends Repository<ProductFeedback, UUID> {
    @Transactional
    ProductFeedback saveAndFlush(ProductFeedback report);

    Optional<ProductFeedback> findById(UUID id);

    @WorkspaceAgnostic("An authenticated draft callback identifies the report before it can bind an organization")
    @Query(value = "SELECT public.runtime_report_organization(:id)", nativeQuery = true)
    Optional<Long> organization(@Param("id") UUID id);

    List<ProductFeedback> findAllById(Iterable<UUID> ids);

    boolean existsById(UUID id);

    /** Serializes the account's quota check and insert across every server and workspace. Reads no rows. */
    @WorkspaceAgnostic("Account-wide submission lock; reads no workspace data")
    @Query(
            value =
                    "SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended('product-feedback-submit:' || CAST(:accountId AS text), 0))) locked",
            nativeQuery = true)
    int lockSubmission(@Param("accountId") long accountId);

    @WorkspaceAgnostic("The daily report limit counts the account's own reports across workspaces and none")
    long countByAccountIdAndCreatedAtGreaterThanEqual(long accountId, Instant since);

    @WorkspaceAgnostic("A person's own reports, from every workspace they sent one from")
    @Query(
            value = "SELECT DISTINCT workspace_id FROM product_feedback"
                    + " WHERE account_id = :accountId AND workspace_id IS NOT NULL",
            nativeQuery = true)
    List<Long> findWorkspacesOfReports(@Param("accountId") long accountId);

    @WorkspaceAgnostic("An instance administrator changes a report from any workspace")
    @Query(
            value = "SELECT workspace_id FROM product_feedback WHERE id = :id AND workspace_id IS NOT NULL",
            nativeQuery = true)
    Optional<Long> findWorkspaceOfReport(@Param("id") UUID id);

    /** One slice of every report. The slices partition them: a resolved report is closed, whatever its filing says. */
    @WorkspaceAgnostic("Instance administrators read product feedback from every workspace and from none")
    @Query(value = """
                    SELECT p.* FROM product_feedback p LEFT JOIN product_feedback_filing f ON f.feedback_id = p.id
                    WHERE :status = 'ALL'
                       OR (:status = 'RESOLVED'
                           AND (p.resolved_at IS NOT NULL OR (f.state = 'HANDED_OVER' AND f.issue_open = false)))
                       OR (p.resolved_at IS NULL AND (
                           (:status = 'OPEN' AND (f.feedback_id IS NULL OR f.state IN ('SAVED', 'STOPPED')))
                           OR (:status = 'IN_FLIGHT' AND (f.state IN
                               ('DRAFT_QUEUED', 'DRAFTING', 'DRAFT_WAITING', 'ANSWERED', 'HELD', 'QUEUED')
                               OR (f.state = 'HANDED_OVER' AND f.issue_open IS NULL)))
                           OR (:status = 'ON_GITHUB' AND f.state = 'HANDED_OVER' AND f.issue_open = true)))
                    ORDER BY CASE WHEN :status = 'RESOLVED' THEN COALESCE(p.resolved_at, p.created_at)
                             ELSE p.created_at END DESC
                    """, countQuery = """
                    SELECT count(*) FROM product_feedback p LEFT JOIN product_feedback_filing f ON f.feedback_id = p.id
                    WHERE :status = 'ALL'
                       OR (:status = 'RESOLVED'
                           AND (p.resolved_at IS NOT NULL OR (f.state = 'HANDED_OVER' AND f.issue_open = false)))
                       OR (p.resolved_at IS NULL AND (
                           (:status = 'OPEN' AND (f.feedback_id IS NULL OR f.state IN ('SAVED', 'STOPPED')))
                           OR (:status = 'IN_FLIGHT' AND (f.state IN
                               ('DRAFT_QUEUED', 'DRAFTING', 'DRAFT_WAITING', 'ANSWERED', 'HELD', 'QUEUED')
                               OR (f.state = 'HANDED_OVER' AND f.issue_open IS NULL)))
                           OR (:status = 'ON_GITHUB' AND f.state = 'HANDED_OVER' AND f.issue_open = true)))
                    """, nativeQuery = true)
    Page<ProductFeedback> findForAdmin(@Param("status") String status, Pageable pageable);

    List<ProductFeedback> findAllByAccountIdOrderByCreatedAtDesc(long accountId);

    List<ProductFeedback> findAllByAccountId(long accountId);
}
