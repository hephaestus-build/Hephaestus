package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.aimodels.contract.ReportDraftCleanup;
import de.tum.cit.aet.hephaestus.aimodels.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.operations.productfeedback.IssueErasure;
import de.tum.cit.aet.hephaestus.operations.productfeedback.ProductFeedbackConsentRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Draft admission, completion and issue writes lock the filing first. Issue erasure takes those locks for an account
 * or workspace. The account or workspace lock prevents a new submission between the two queries.
 * Lock the reports separately because a report can have no filing.
 */
@Component
@Order(26) // Take the filings before Delivery moves the actions of the unclaimed account (35).
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReportDeletion implements AccountAbsorptionContributor {
    private static final RowMapper<UUID> REPORT_ID = (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class));

    private final IssueErasure issues;
    private final ReportDraftCleanup drafts;
    private final Optional<ProductFeedbackDrafts.Queue> draftRuns;
    private final JdbcClient jdbc;
    private final ProductFeedbackConsentRepository consents;

    @Override
    public void absorb(long claimedAccountId, long unclaimedAccountId) {
        ofAccount(unclaimedAccountId);
    }

    @Transactional
    public void eraseAccount(long accountId) {
        ofAccount(accountId);
        consents.deleteAllByAccountId(accountId);
    }

    private void ofAccount(long accountId) {
        issues.ofAccount(accountId);
        deleteLocked(jdbc.sql("SELECT id FROM product_feedback WHERE account_id = ? ORDER BY id FOR UPDATE")
                .param(accountId)
                .query(REPORT_ID)
                .list());
    }

    public void ofWorkspace(long workspaceId) {
        issues.ofWorkspace(workspaceId);
        deleteLocked(jdbc.sql("SELECT id FROM product_feedback WHERE workspace_id = ? ORDER BY id FOR UPDATE")
                .param(workspaceId)
                .query(REPORT_ID)
                .list());
    }

    /** The filing store erases issues in an earlier step. A replay can still find filings in the restored database. */
    public int selected(List<UUID> ids) {
        if (ids.isEmpty()) return 0;
        jdbc.sql("""
                        SELECT feedback_id FROM product_feedback_filing
                        WHERE feedback_id = ANY(?) ORDER BY feedback_id FOR UPDATE
                        """)
                .param(new SqlArrayValue("uuid", ids.toArray()))
                .query(REPORT_ID)
                .list();
        return deleteLocked(jdbc.sql("SELECT id FROM product_feedback WHERE id = ANY(?) ORDER BY id FOR UPDATE")
                .param(new SqlArrayValue("uuid", ids.toArray()))
                .query(REPORT_ID)
                .list());
    }

    /** A run that ended already lost its text. Only the generation that still waits can hold any. */
    private List<ProductFeedbackDrafts.Subject> waiting(List<UUID> reports) {
        return jdbc.sql("""
                        SELECT feedback_id, attempt FROM product_feedback_filing
                        WHERE feedback_id = ANY(?) AND state IN ('DRAFT_QUEUED', 'DRAFTING', 'DRAFT_WAITING')
                        ORDER BY feedback_id
                        """)
                .param(new SqlArrayValue("uuid", reports.toArray()))
                .query((rs, row) -> new ProductFeedbackDrafts.Subject(
                        Objects.requireNonNull(rs.getObject("feedback_id", UUID.class)), rs.getInt("attempt")))
                .list();
    }

    private int deleteLocked(List<UUID> reports) {
        if (reports.isEmpty()) return 0;
        draftRuns.ifPresent(queue -> waiting(reports).forEach(queue::erase));
        drafts.forgetDrafts(reports);
        return jdbc.sql("DELETE FROM product_feedback WHERE id = ANY(?)")
                .param(new SqlArrayValue("uuid", reports.toArray()))
                .update();
    }
}
