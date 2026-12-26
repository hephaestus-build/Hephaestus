package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeLocks;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.PresentPractice;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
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

    private final ReviewPracticeQueries practices;
    private final PracticeVersions present;
    private final PracticeLocks locks;
    private final ItemDescriptorRegistry descriptors;
    private final ReviewGate gate;

    @Override
    public Map<String, Long> inUse(long workspaceId, Collection<String> slugs) {
        return practices.idsInUse(workspaceId, Set.copyOf(slugs));
    }

    @Override
    public Map<Long, String> slugsInUse(long workspaceId, Set<Long> practiceIds) {
        Map<Long, String> slugs = new LinkedHashMap<>();
        present.practices(workspaceId, practiceIds).values().stream()
                .filter(PresentPractice::inUse)
                .forEach(practice -> slugs.put(practice.id(), practice.slug()));
        return Collections.unmodifiableMap(slugs);
    }

    @Override
    public Optional<HeldPractice> holdInUse(long workspaceId, long practiceId) {
        return locks.holdInUse(workspaceId, practiceId)
                .map(practice -> new HeldPractice(practice.slug(), practice.kind()));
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
        var unreviewed = practices.inUseById(workspaceId, Set.copyOf(practiceIds)).values().stream()
                .filter(practice -> gate.selectable(practice, descriptor).isEmpty())
                .map(PracticeFacts::slug)
                .sorted()
                .toList();
        return new Verdict(true, unreviewed);
    }
}
