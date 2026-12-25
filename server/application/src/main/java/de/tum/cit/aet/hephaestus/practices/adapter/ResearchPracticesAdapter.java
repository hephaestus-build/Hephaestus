package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.ResearchPractices;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ResearchPracticesAdapter implements ResearchPractices {
    private final ResearchPracticeRepository rows;
    private final BundledStandards bundled;

    @Override
    public List<ResearchPractice> practices(long workspaceId, Set<Long> practiceIds) {
        return rows.practices(workspaceId, practiceIds.toArray(Long[]::new)).stream()
                .map(row -> new ResearchPractice(row.getId(), row.getCatalogSlug()))
                .toList();
    }

    @Override
    public List<ResearchVersion> versions(long workspaceId, Set<Long> versionIds) {
        return rows.versions(workspaceId, versionIds.toArray(Long[]::new)).stream()
                .map(row -> new ResearchVersion(row.getId(), row.getPracticeId(), row.getReviewDigest()))
                .toList();
    }

    @Override
    public Map<String, ShippedDefinition> shipped() {
        return bundled.bySlug();
    }
}
