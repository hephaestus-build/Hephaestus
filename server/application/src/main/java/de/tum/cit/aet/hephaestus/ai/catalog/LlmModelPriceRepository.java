package de.tum.cit.aet.hephaestus.ai.catalog;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

@WorkspaceAgnostic("Instance model price history is global (app_admin-owned), not tenant-scoped.")
@Transactional(readOnly = true)
public interface LlmModelPriceRepository extends JpaRepository<LlmModelPrice, Long> {
    Optional<LlmModelPrice> findByIdAndModelId(Long id, Long modelId);

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.ai.catalog.LlmModelPriceDTO(
                p.id, p.pricingMode, p.per1mInputUsd, p.per1mOutputUsd, p.per1mCacheReadUsd,
                p.per1mCacheWriteUsd, p.currency, p.note, p.effectiveFrom, p.effectiveTo)
            FROM LlmModelPrice p WHERE p.model.id = :modelId
            AND p.pricingMode = de.tum.cit.aet.hephaestus.ai.catalog.PricingMode.PRICED
            AND (p.per1mCacheReadUsd IS NULL OR p.per1mCacheWriteUsd IS NULL)
            ORDER BY p.id DESC
            """)
    Page<LlmModelPriceDTO> findIncomplete(@Param("modelId") Long modelId, Pageable pageable);

    /** {@code ux_llm_model_price_open} guarantees at most one open row per model. */
    Optional<LlmModelPrice> findByModelIdAndEffectiveToIsNull(Long modelId);

    List<LlmModelPrice> findByModelIdInAndEffectiveToIsNull(Collection<Long> modelIds);
}
