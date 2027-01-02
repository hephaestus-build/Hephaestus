package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * A Workflow that is on, with what decides whether it reviews an item.
 *
 * @param itemKind the kind of work in the words that the tools share
 * @param events the events that start a Review, without those that an admin turned off
 * @param required the parts of the item that its questions cannot do without. A relation is not one: a tool does not
 *     declare those that start at other work, such as the pull request that closes an issue
 * @param relations the relations of the item that its questions read
 * @param roles the roles on the item whose holders its questions are about
 * @param turnedOffAt when an admin last turned it off, also after it is on again
 */
public record WorkflowInUse(
        long workspaceId,
        String key,
        String name,
        long versionId,
        String itemKind,
        Set<String> events,
        Set<String> required,
        Set<String> relations,
        Set<AboutRole> roles,
        boolean needsModel,
        @Nullable Instant turnedOffAt) {
    public WorkflowInUse {
        events = Set.copyOf(events);
        required = Set.copyOf(required);
        relations = Set.copyOf(relations);
        roles = Set.copyOf(roles);
    }

    public boolean supportsRoles(ItemDescriptor item, Kind declared) {
        return item.reviewable()
                && itemKind.equals(declared.common())
                && roles.stream().map(AboutRole::person).allMatch(declared.roles()::contains);
    }

    /** Whether the tool of the item knows each role and each part that the questions need. */
    public boolean canReview(ItemDescriptor item, Kind declared) {
        if (!supportsRoles(item, declared)) return false;
        var parts = item.reviewParts().stream().map(ReviewPart::part).collect(Collectors.toCollection(HashSet::new));
        // A source can also read parts that no practice names on their own, such as the commits of a pull request.
        parts.addAll(item.rest().values());
        return parts.containsAll(required);
    }

    /** A Workflow that reads the issue that a pull request closes also starts when that issue is edited. */
    public boolean startsAt(Collection<EventType> happened) {
        return happened.stream().map(EventType::wire).anyMatch(events::contains)
                || (relations.contains("closes") && happened.contains(EventType.CLOSED_ISSUE_EDITED));
    }

    /** What a Review from before the last stop left open stays open, so nothing of it is caught up later. */
    public boolean wasOffSince(Instant asked) {
        return turnedOffAt != null && !turnedOffAt.isBefore(asked);
    }
}
