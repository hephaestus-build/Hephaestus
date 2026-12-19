package de.tum.cit.aet.hephaestus.reviews.practices.review;

import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeItemOptions;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.UncapturableReads;
import de.tum.cit.aet.hephaestus.practices.UnofferedItemCapabilities;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewedByKind;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final PracticeRepository practices;
    private final PracticeItemOptions items;
    private final JsonMapper json;
    private final ClasspathSourceCatalogRegistry sources;

    /**
     * The practices that run on this review. An event review runs those that the joined occasions select, and those
     * that an earlier occasion still owes ({@code carried}): they wait for the item's checks, or their review was replaced.
     */
    @Transactional(readOnly = true)
    public GateDecision evaluate(
            ReviewWorkspace workspace,
            ItemSnapshot item,
            ReviewOrigin origin,
            Set<ItemEventName> occasions,
            Set<Long> carried,
            Collection<Long> selected) {
        if (workspace.id() != item.item().workspaceId())
            throw new InvalidInputException("The item belongs to another workspace.");
        var refusal = refusal(workspace, origin);
        if (refusal.isPresent()) return refusal.orElseThrow();
        var descriptor = items.require(item.item().kind());
        var matched = practices
                .findByWorkspaceIdAndKind(workspace.id(), item.item().kind())
                .stream()
                .filter(p -> selected.isEmpty() || selected.contains(p.getId()))
                .filter(p -> runnable(p, descriptor, item.state(), origin, occasions, carried.contains(p.getId())))
                .toList();
        if (matched.isEmpty())
            return new GateDecision.Skip(ReviewRefusal.NO_PRACTICE, ReviewRequestReason.NO_ACTIVE_PRACTICE);
        return new GateDecision.Run(
                workspace, matched, workspace.reviewSettings().rolloutRevision(), origin);
    }

    /**
     * The one practice that a trial tries, in the version it tries. It is loaded by its id, so a draft practice runs
     * here and nowhere else (ADR 0118 decision 7).
     */
    @Transactional(readOnly = true)
    public GateDecision trial(
            ReviewWorkspace workspace, ItemSnapshot item, Practice practice, PracticeVersion version) {
        if (workspace.id() != item.item().workspaceId()
                || !Objects.equals(practice.getWorkspace().getId(), workspace.id()))
            throw new InvalidInputException("The item belongs to another workspace.");
        var refusal = refusal(workspace, ReviewOrigin.TRIAL);
        if (refusal.isPresent()) return refusal.orElseThrow();
        var definition = json.convertValue(version.getDefinition(), PracticeDefinition.class);
        var trialRefusal = practice.getKind().equals(item.item().kind())
                ? refusal(definition, items.require(item.item().kind()))
                : TrialRefusal.OTHER_KIND;
        if (trialRefusal != null) return GateDecision.Skip.trial(trialRefusal);
        return new GateDecision.Run(
                workspace, List.of(practice), workspace.reviewSettings().rolloutRevision(), ReviewOrigin.TRIAL);
    }

    Optional<GateDecision.Skip> refusal(ReviewWorkspace workspace, ReviewOrigin origin) {
        if (!workspace.active())
            return Optional.of(
                    new GateDecision.Skip(ReviewRefusal.WORKSPACE_INACTIVE, ReviewRequestReason.WORKSPACE_INACTIVE));
        if (!Boolean.TRUE.equals(workspace.features().practicesEnabled()))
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

    /**
     * Whether the practice runs on this occasion. A stored version is not revalidated, so a practice whose events or
     * About role the item kind does not offer, or whose reads the current source catalog cannot capture for it, is
     * never selected: capture would withhold it on every review and leave each review partial.
     */
    private boolean runnable(
            Practice practice,
            ItemDescriptor descriptor,
            Map<String, String> state,
            ReviewOrigin origin,
            Set<ItemEventName> occasions,
            boolean carried) {
        var definition = selectable(practice, descriptor).orElse(null);
        if (definition == null) return false;
        if (origin != ReviewOrigin.EVENT) return true;
        return (carried || occasions.stream().anyMatch(definition.reviewOn().events()::contains))
                && definition.reviewOn().state().entrySet().stream()
                        .allMatch(e ->
                                state.containsKey(e.getKey()) && e.getValue().contains(state.get(e.getKey())));
    }

    /**
     * The definition of a practice that Hephaestus reviews, whose events and About role its item kind offers, and whose
     * reads the current source catalog can capture for that kind.
     */
    public Optional<PracticeDefinition> selectable(Practice practice, ItemDescriptor descriptor) {
        return selectable(
                json.convertValue(practice.getCurrentVersion().getDefinition(), PracticeDefinition.class), descriptor);
    }

    private Optional<PracticeDefinition> selectable(PracticeDefinition definition, ItemDescriptor descriptor) {
        return refusal(definition, descriptor) == null ? Optional.of(definition) : Optional.empty();
    }

    /** Why the definition is not selectable for the item kind, or null when it is. */
    private @Nullable TrialRefusal refusal(PracticeDefinition definition, ItemDescriptor descriptor) {
        if (definition.reviewedBy().by() != ReviewedByKind.HEPHAESTUS) return TrialRefusal.NOT_REVIEWED_BY_HEPHAESTUS;
        if (UnofferedItemCapabilities.of(descriptor, definition) != null) return TrialRefusal.UNOFFERED_CAPABILITIES;
        if (UncapturableReads.of(sources, definition.reads(), descriptor.kind().value()) != null)
            return TrialRefusal.UNCAPTURABLE_READS;
        return null;
    }
}
