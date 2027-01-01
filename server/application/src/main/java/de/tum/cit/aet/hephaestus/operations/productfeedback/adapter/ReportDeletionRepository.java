package de.tum.cit.aet.hephaestus.operations.productfeedback.adapter;

import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReportDeletionRepository {
    private static final RowMapper<UUID> REPORT_ID = (rs, row) -> Objects.requireNonNull(rs.getObject(1, UUID.class));

    private final JdbcClient jdbc;

    @WorkspaceAgnostic("An account can file reports in several workspaces and without a workspace")
    public List<UUID> lockAccount(long accountId) {
        return jdbc.sql("SELECT id FROM product_feedback WHERE account_id = ? ORDER BY id FOR UPDATE")
                .param(accountId)
                .query(REPORT_ID)
                .list();
    }

    public List<UUID> lockWorkspace(long workspaceId) {
        return jdbc.sql("SELECT id FROM product_feedback WHERE workspace_id = ? ORDER BY id FOR UPDATE")
                .param(workspaceId)
                .query(REPORT_ID)
                .list();
    }

    @WorkspaceAgnostic("The approved erasure selects exact report IDs across the account's workspaces")
    public List<UUID> lockSelected(List<UUID> ids) {
        jdbc.sql("""
            SELECT feedback_id FROM product_feedback_filing
            WHERE feedback_id = ANY(?) ORDER BY feedback_id FOR UPDATE
            """)
                .param(new SqlArrayValue("uuid", ids.toArray()))
                .query(REPORT_ID)
                .list();
        return jdbc.sql("SELECT id FROM product_feedback WHERE id = ANY(?) ORDER BY id FOR UPDATE")
                .param(new SqlArrayValue("uuid", ids.toArray()))
                .query(REPORT_ID)
                .list();
    }

    /** A run that ended already lost its text. Only the generation that still waits can hold any. */
    public List<ProductFeedbackDrafts.Subject> waiting(List<UUID> reports) {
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

    @WorkspaceAgnostic("Delete only the locked reports after their drafts have been removed")
    public int deleteLocked(List<UUID> reports) {
        return jdbc.sql("DELETE FROM product_feedback WHERE id = ANY(?)")
                .param(new SqlArrayValue("uuid", reports.toArray()))
                .update();
    }
}
