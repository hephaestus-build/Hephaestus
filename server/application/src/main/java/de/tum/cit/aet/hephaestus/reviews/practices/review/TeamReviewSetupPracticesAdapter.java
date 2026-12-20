package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.framework.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.practices.spi.TeamReviewSetupPractices;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reviews answers for a team setup: it owns the review gate and reads the practices and the item kinds. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TeamReviewSetupPracticesAdapter implements TeamReviewSetupPractices {

    private final PracticeRepository practices;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewGate gate;

    @Override
    public Map<String, Long> inUse(long workspaceId, Collection<String> slugs) {
        // Entity reads hide drafts. The state check keeps out any other practice that is not in use.
        return practices.findByWorkspaceIdAndSlugIn(workspaceId, slugs).stream()
                .filter(practice -> practice.getState() == PracticeState.ACTIVE)
                .collect(Collectors.toMap(Practice::getSlug, Practice::getId));
    }

    @Override
    public Verdict review(long workspaceId, String kind, Collection<Long> practiceIds) {
        var itemKind = new ItemKind(kind);
        var descriptor = descriptors
                .descriptorFor(itemKind)
                .filter(ItemDescriptor::reviewable)
                .orElse(null);
        if (!itemKind.isTeamWork() || descriptor == null) return new Verdict(false, List.of());
        // A practice that the review gate never selects would make every review request of the set fail.
        var unreviewed = practices.findByWorkspaceIdAndIdIn(workspaceId, practiceIds).stream()
                .filter(practice -> gate.selectable(practice, descriptor).isEmpty())
                .map(Practice::getSlug)
                .sorted()
                .toList();
        return new Verdict(true, unreviewed);
    }
}
