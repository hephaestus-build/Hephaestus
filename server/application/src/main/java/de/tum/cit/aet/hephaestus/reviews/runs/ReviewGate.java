package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries.ReviewWorkspace;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.requests.GateDecision;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRefusal;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ReviewGate {
    private final WorkflowsInUse workflows;
    private final ItemDescriptorRegistry items;
    private final ReviewPermission permission;

    /**
     * The Workflows that review the item. An event starts those that name one of the joined occasions, and those that an
     * earlier occasion still owes ({@code carried}). Work that is still a draft starts none by an event.
     */
    @Transactional(readOnly = true)
    public GateDecision evaluate(
            ReviewWorkspace workspace,
            ItemSnapshot item,
            ReviewOrigin origin,
            Set<EventType> occasions,
            Set<String> carried,
            Collection<String> selected) {
        if (workspace.id() != item.item().workspaceId())
            throw new InvalidInputException("The item belongs to another workspace.");
        var refusal = refusal(workspace, origin);
        if (refusal.isPresent()) return refusal.orElseThrow();
        var descriptor = items.require(item.item().kind());
        var declared = items.declared(item.item().kind());
        boolean event = origin == ReviewOrigin.EVENT;
        boolean draft = "DRAFT".equals(item.state().get("draftStatus"));
        var matched = workflows.all(workspace.id()).stream()
                .filter(workflow -> selected.isEmpty() || selected.contains(workflow.key()))
                .filter(workflow -> workflow.canReview(descriptor, declared))
                .filter(workflow ->
                        !event || (!draft && (carried.contains(workflow.key()) || workflow.startsAt(occasions))))
                .toList();
        if (matched.isEmpty())
            return new GateDecision.Skip(ReviewRefusal.NO_PRACTICE, ReviewRequestReason.NO_ACTIVE_PRACTICE);
        return new GateDecision.Run(matched);
    }

    public Optional<GateDecision.Skip> refusal(ReviewWorkspace workspace, ReviewOrigin origin) {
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
}
