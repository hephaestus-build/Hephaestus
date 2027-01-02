package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.workflows.ReviewWorkflows;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowInUse;
import de.tum.cit.aet.hephaestus.reviews.workflows.WorkflowsInUse;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * The Workflows that the Reviews of an item left without an answer and still owe. To turn a Workflow off ends what the
 * Reviews from before then owe, so none of it runs when it is on again.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OwedWorkflows {
    private final ReviewWorkflows reviewed;
    private final WorkflowsInUse workflows;

    public Set<String> ofItem(long workspaceId, long itemId, Collection<String> reasons) {
        return since(
                workspaceId,
                reviewed.owed(workspaceId, itemId, null, reasons, ReviewWithholdings.NOT_OWED_AFTER_HANDOVER));
    }

    public Set<String> atVersion(long workspaceId, long itemId, String version, Collection<String> reasons) {
        return since(
                workspaceId,
                reviewed.owed(workspaceId, itemId, version, reasons, ReviewWithholdings.NOT_OWED_AFTER_HANDOVER));
    }

    private Set<String> since(long workspaceId, List<ReviewWorkflows.Owed> owed) {
        if (owed.isEmpty()) return Set.of();
        Map<String, WorkflowInUse> inUse =
                workflows.all(workspaceId).stream().collect(Collectors.toMap(WorkflowInUse::key, Function.identity()));
        return owed.stream()
                .filter(one -> {
                    var workflow = inUse.get(one.key());
                    return workflow != null && !workflow.wasOffSince(one.askedAt());
                })
                .map(ReviewWorkflows.Owed::key)
                .collect(Collectors.toUnmodifiableSet());
    }
}
