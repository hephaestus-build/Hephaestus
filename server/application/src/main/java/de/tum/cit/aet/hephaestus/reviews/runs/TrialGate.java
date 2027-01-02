package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.learning.version.UnofferedItemCapabilities;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Whether a trial can try a version of a practice on an item. Only trials still run a practice (ADR 0118). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TrialGate {
    private final ReviewGate gate;
    private final ItemDescriptorRegistry items;
    private final JsonMapper json;

    /** A draft practice runs here and nowhere else, so the caller loads it by its id (ADR 0118 decision 7). */
    void require(ReviewWorkspace workspace, ItemSnapshot item, PracticeFacts practice, PracticeVersionFacts version) {
        if (workspace.id() != item.item().workspaceId() || practice.workspaceId() != workspace.id())
            throw new InvalidInputException("The item belongs to another workspace.");
        gate.refusal(workspace, ReviewOrigin.TRIAL).ifPresent(skip -> {
            throw new ReviewRequestRejected(
                    ReviewRequestRejected.Reason.ITEM_INELIGIBLE, skip.refusal(), skip.eventReason());
        });
        var definition = PracticeDefinition.readable(json, version.definition());
        TrialRefusal refusal;
        if (definition == null || definition.script() != null) refusal = TrialRefusal.CANNOT_RUN;
        else if (!practice.kind().matches(item.item().kind())) refusal = TrialRefusal.OTHER_KIND;
        else refusal = refusal(definition, items.require(item.item().kind()));
        if (refusal != null) throw ReviewRequestRejected.trialRefused(refusal);
    }

    /**
     * Whether work activity can start a review of the practice, because it names a review event. Every other review
     * obeys the switch for requests ({@link ReviewGate#refusal}).
     */
    boolean startsFromActivity(PracticeFacts practice) {
        return !json.convertValue(practice.current().definition(), PracticeDefinition.class)
                .reviewOn()
                .events()
                .isEmpty();
    }

    /**
     * Why no review of an item of its kind selects the practice in use, or empty when one can. A kind without a
     * descriptor offers nothing.
     */
    Optional<TrialRefusal> refusal(PracticeFacts practice, @Nullable ItemDescriptor descriptor) {
        return Optional.ofNullable(
                refusal(json.convertValue(practice.current().definition(), PracticeDefinition.class), descriptor));
    }

    /** Why the definition is not selectable for the item kind, or null when it is. */
    private @Nullable TrialRefusal refusal(PracticeDefinition definition, @Nullable ItemDescriptor descriptor) {
        if (definition.reviewedBy().by() != ReviewedByKind.HEPHAESTUS) return TrialRefusal.NOT_REVIEWED_BY_HEPHAESTUS;
        if (descriptor == null || UnofferedItemCapabilities.of(descriptor, definition) != null)
            return TrialRefusal.UNOFFERED_CAPABILITIES;
        if (UncapturableReads.of(items, definition.reads(), descriptor.kind().value()) != null)
            return TrialRefusal.UNCAPTURABLE_READS;
        return null;
    }
}
