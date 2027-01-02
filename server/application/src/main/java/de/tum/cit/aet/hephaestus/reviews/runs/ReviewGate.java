package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.learning.contract.ReviewedByKind;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.learning.version.UncapturableReads;
import de.tum.cit.aet.hephaestus.learning.version.UnofferedItemCapabilities;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewGate {
    private final ReviewPracticeQueries practices;
    private final ItemDescriptorRegistry items;
    private final IntegrationManifestRegistry manifests;
    private final JsonMapper json;
    private final ReviewPermission permission;

    /**
     * The practices that run on this review. An event review runs those that the joined occasions select, and those
     * that an earlier occasion still owes ({@code carried}): they wait for the item's checks, or their review was replaced.
     */
    @Transactional(readOnly = true)
    public GateDecision evaluate(
            ReviewWorkspace workspace,
            ItemSnapshot item,
            ReviewOrigin origin,
            Set<EventType> occasions,
            Set<Long> carried,
            Collection<Long> selected) {
        if (workspace.id() != item.item().workspaceId())
            throw new InvalidInputException("The item belongs to another workspace.");
        var refusal = refusal(workspace, origin);
        if (refusal.isPresent()) return refusal.orElseThrow();
        var descriptor = items.require(item.item().kind());
        var candidates = practices.inUseForKind(workspace.id(), item.item().kind()).stream()
                .filter(p -> selected.isEmpty() || selected.contains(p.id()))
                .flatMap(p -> selectable(p, descriptor).stream().map(definition -> new Candidate(p, definition)))
                .toList();
        return select(workspace, item.state(), origin, occasions, carried, candidates);
    }

    record Candidate(PracticeFacts practice, PracticeDefinition definition) {}

    static GateDecision select(
            ReviewWorkspace workspace,
            Map<String, String> state,
            ReviewOrigin origin,
            Set<EventType> occasions,
            Set<Long> carried,
            List<Candidate> candidates) {
        var matched = candidates.stream()
                .filter(candidate -> runnable(
                        candidate,
                        state,
                        origin,
                        occasions,
                        carried.contains(candidate.practice().id())))
                .map(Candidate::practice)
                .toList();
        if (matched.isEmpty())
            return new GateDecision.Skip(ReviewRefusal.NO_PRACTICE, ReviewRequestReason.NO_ACTIVE_PRACTICE);
        return new GateDecision.Run(workspace, matched, origin);
    }

    /**
     * The one practice that a trial tries, in the version it tries. It is loaded by its id, so a draft practice runs
     * here and nowhere else (ADR 0118 decision 7).
     */
    @Transactional(readOnly = true)
    public GateDecision trial(
            ReviewWorkspace workspace, ItemSnapshot item, PracticeFacts practice, PracticeVersionFacts version) {
        if (workspace.id() != item.item().workspaceId() || practice.workspaceId() != workspace.id())
            throw new InvalidInputException("The item belongs to another workspace.");
        var refusal = refusal(workspace, ReviewOrigin.TRIAL);
        if (refusal.isPresent()) return refusal.orElseThrow();
        var definition = PracticeDefinition.readable(json, version.definition());
        TrialRefusal trialRefusal;
        if (definition == null || definition.script() != null) trialRefusal = TrialRefusal.CANNOT_RUN;
        else if (!items.common(item.item().kind()).equals(practice.kind().value()))
            trialRefusal = TrialRefusal.OTHER_KIND;
        else trialRefusal = refusal(definition, items.require(item.item().kind()));
        if (trialRefusal != null) return GateDecision.Skip.trial(trialRefusal);
        return new GateDecision.Run(workspace, List.of(practice), ReviewOrigin.TRIAL);
    }

    Optional<GateDecision.Skip> refusal(ReviewWorkspace workspace, ReviewOrigin origin) {
        if (!workspace.active())
            return Optional.of(
                    new GateDecision.Skip(ReviewRefusal.WORKSPACE_INACTIVE, ReviewRequestReason.WORKSPACE_INACTIVE));
        if (!permission.enabled() || !Boolean.TRUE.equals(workspace.features().practicesEnabled()))
            return Optional.of(
                    new GateDecision.Skip(ReviewRefusal.PRACTICES_DISABLED, ReviewRequestReason.PRACTICES_DISABLED));
        boolean enabled = Boolean.TRUE.equals(
                origin == ReviewOrigin.EVENT
                        ? workspace.features().eventReviewsEnabled()
                        : workspace.features().requestReviewsEnabled());
        if (!enabled)
            return Optional.of(new GateDecision.Skip(
                    origin == ReviewOrigin.EVENT
                            ? ReviewRefusal.EVENT_REVIEWS_DISABLED
                            : ReviewRefusal.REQUESTED_REVIEWS_DISABLED,
                    ReviewRequestReason.GATE_WITHHELD));
        return Optional.empty();
    }

    private static boolean runnable(
            Candidate candidate,
            Map<String, String> state,
            ReviewOrigin origin,
            Set<EventType> occasions,
            boolean carried) {
        if (origin != ReviewOrigin.EVENT) return true;
        var definition = candidate.definition();
        if ("DRAFT".equals(state.get("draftStatus"))
                && !definition.reviewOn().state().containsKey("draftStatus")) return false;
        return (carried
                        || occasions.stream()
                                .map(EventType::wire)
                                .anyMatch(definition.reviewOn().events()::contains))
                && definition.reviewOn().state().entrySet().stream()
                        .allMatch(e ->
                                state.containsKey(e.getKey()) && e.getValue().contains(state.get(e.getKey())));
    }

    /**
     * The definition of a practice that Hephaestus reviews and no admin stopped, whose events and About role its item
     * kind offers, and whose reads the integration can capture for that kind.
     */
    public Optional<PracticeDefinition> selectable(PracticeFacts practice, ItemDescriptor descriptor) {
        if (practice.stopped()) return Optional.empty();
        return selectable(json.convertValue(practice.current().definition(), PracticeDefinition.class), descriptor);
    }

    /**
     * Whether work activity can start a review of the practice, because it names a review event. Every other review
     * obeys the switch for requests ({@link #refusal(ReviewWorkspace, ReviewOrigin)}).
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

    private Optional<PracticeDefinition> selectable(PracticeDefinition definition, ItemDescriptor descriptor) {
        return refusal(definition, descriptor) == null ? Optional.of(definition) : Optional.empty();
    }

    /** Why the definition is not selectable for the item kind, or null when it is. */
    private @Nullable TrialRefusal refusal(PracticeDefinition definition, @Nullable ItemDescriptor descriptor) {
        if (definition.reviewedBy().by() != ReviewedByKind.HEPHAESTUS) return TrialRefusal.NOT_REVIEWED_BY_HEPHAESTUS;
        if (descriptor == null
                || UnofferedItemCapabilities.of(
                                manifests.kind(descriptor.kind()).orElseThrow(), definition)
                        != null) return TrialRefusal.UNOFFERED_CAPABILITIES;
        if (UncapturableReads.of(items, definition.reads(), descriptor.kind().value()) != null)
            return TrialRefusal.UNCAPTURABLE_READS;
        return null;
    }
}
