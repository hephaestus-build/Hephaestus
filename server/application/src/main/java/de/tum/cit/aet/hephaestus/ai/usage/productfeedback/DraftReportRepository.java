package de.tum.cit.aet.hephaestus.ai.usage.productfeedback;

import de.tum.cit.aet.hephaestus.ai.usage.LlmUsageEvent;
import de.tum.cit.aet.hephaestus.ai.usage.contract.ReportDraftCleanup;
import java.util.Collection;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Account and workspace removal also run without the model proxy or a draft worker. */
@Transactional(readOnly = true)
interface DraftReportRepository extends Repository<LlmUsageEvent, UUID>, ReportDraftCleanup {
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    default void forgetDrafts(Collection<UUID> reportIds) {
        if (reportIds.isEmpty()) return;
        detachCalls(reportIds.toArray(UUID[]::new));
    }

    @Transactional(propagation = Propagation.MANDATORY)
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
}
