package de.tum.cit.aet.hephaestus.aimodels.productfeedback;

import de.tum.cit.aet.hephaestus.aimodels.contract.ReportDraftCleanup;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmUsageEvent;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Account and workspace removal also run without the model proxy or a draft worker. */
interface DraftReportRepository extends Repository<LlmUsageEvent, UUID>, ReportDraftCleanup {
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    default void forgetDrafts(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return;
        var runs = lockRuns(reportIds.stream().map(UUID::toString).toArray(String[]::new))
                .toArray(UUID[]::new);
        // A prior erasure step can detach a call from its report but leave it linked to a run.
        // Deleting that run clears the link. Lock those calls before settlement takes the budget,
        // in the same order as a late measurement after the filing is gone.
        if (runs.length != 0) lockCalls(runs);
        detachCalls(reportIds.toArray(UUID[]::new));
        if (runs.length != 0) deleteRuns(runs);
    }

    @NativeQuery("""
            SELECT id FROM agent_run
            WHERE workspace_id IS NULL AND kind = 'DRAFT_REPORT' AND split_part(concurrency_key, ':', 2) = ANY(:reports)
            ORDER BY id FOR UPDATE
            """)
    List<UUID> lockRuns(@Param("reports") String[] reports);

    @NativeQuery("""
            SELECT count(*) FROM (
                SELECT id FROM llm_usage_event
                WHERE workspace_id IS NULL AND run_id = ANY(:runs)
                ORDER BY id FOR UPDATE
            ) held
            """)
    long lockCalls(@Param("runs") UUID[] runs);

    @Modifying
    @NativeQuery("""
            UPDATE llm_usage_event SET source_id = gen_random_uuid(),
                call_state = CASE WHEN call_state = 'OPEN' THEN 'SETTLED' ELSE call_state END,
                measurement_verification = CASE WHEN call_state = 'OPEN' THEN 'UNVERIFIABLE' ELSE measurement_verification END,
                pricing_state = CASE WHEN call_state = 'OPEN' THEN 'UNPRICED' ELSE pricing_state END,
                cost_usd = CASE WHEN call_state = 'OPEN' THEN NULL ELSE cost_usd END,
                unreported_calls = CASE WHEN call_state = 'OPEN' THEN 1 ELSE unreported_calls END
            WHERE source_type = 'PRODUCT_FEEDBACK_DRAFT' AND workspace_id IS NULL AND source_id = ANY(:reports)
            """)
    void detachCalls(@Param("reports") UUID[] reports);

    @Modifying
    @NativeQuery("DELETE FROM agent_run WHERE workspace_id IS NULL AND kind = 'DRAFT_REPORT' AND id = ANY(:runs)")
    void deleteRuns(@Param("runs") UUID[] runs);
}
