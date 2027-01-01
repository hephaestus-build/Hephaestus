package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * A practice in feedback mode Off records checks at the milestones of its work, not on every push: its feedback
 * reaches no one, so a continuing occasion leaves it out, and the review of a push stays as short as the practices whose
 * feedback someone reads. A practice that reviews on no milestone or outcome of the item kind, such as one of a
 * conversation thread, has no other moment, so its continuing occasions keep it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class OffPracticeMilestones {
    private final ReviewPracticeQueries practiceQueries;
    private final FeedbackModeQuery feedbackModes;
    private final ItemDescriptorRegistry itemOptions;
    private final JsonMapper json;

    /** Whether every one of {@code occasions} continues: none of them is a milestone or an outcome. */
    boolean continuing(ItemKind kind, Collection<ItemEventName> occasions) {
        return occasions.stream().allMatch(name -> itemOptions.occasion(kind, name) == OccasionKind.CONTINUING);
    }

    /** {@link #waitingForAMilestone(long, ItemKind, Collection)} for the practices of these IDs that are in use. */
    Set<Long> waitingForAMilestone(long workspaceId, ItemKind kind, Set<Long> practiceIds) {
        return waitingForAMilestone(
                workspaceId,
                kind,
                practiceQueries.inUseById(workspaceId, practiceIds).values());
    }

    /** The practices that a continuing occasion of {@code kind} leaves out until a milestone. */
    Set<Long> waitingForAMilestone(long workspaceId, ItemKind kind, Collection<PracticeFacts> practices) {
        var modes = feedbackModes.effectiveModes(
                workspaceId, practices.stream().map(PracticeFacts::id).toList());
        var moments = itemOptions.require(kind).events().stream()
                .filter(event -> event.occasion() != OccasionKind.CONTINUING)
                .map(ItemEventDefinition::name)
                .map(ItemEventName::common)
                .collect(Collectors.toSet());
        return practices.stream()
                .filter(practice -> modes.getOrDefault(practice.id(), FeedbackMode.OFF) == FeedbackMode.OFF)
                .filter(
                        practice -> json
                                .convertValue(practice.current().definition(), PracticeDefinition.class)
                                .reviewOn()
                                .events()
                                .stream()
                                .anyMatch(moments::contains))
                .map(PracticeFacts::id)
                .collect(Collectors.toUnmodifiableSet());
    }
}
