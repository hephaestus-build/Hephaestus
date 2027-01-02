package de.tum.cit.aet.hephaestus.context.sync.scm;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side.NEW;
import static de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side.OLD;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmDomainEvent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventIdentity;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.events.ScmEventPayload.IssueData;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventChange.Side;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * What an event of a repository changed on its own item. An event whose name already says it, such as a merge, has no
 * change. A title, a description and the list of closed issues are not copied: their change has no content.
 */
final class ScmEventChanges {
    private ScmEventChanges() {}

    static List<ItemEventChange> of(ScmDomainEvent.ContextualEvent event) {
        return switch (event) {
            case ScmDomainEvent.PullRequestSynchronized push -> heads(push);
            case ScmDomainEvent.PullRequestUpdated updated -> texts(updated.changedFields());
            case ScmDomainEvent.PullRequestReviewRequested asked -> List.of(reviewer(asked.reviewerId(), NEW));
            case ScmDomainEvent.PullRequestReviewRequestRemoved removed -> List.of(reviewer(removed.reviewerId(), OLD));
            case ScmDomainEvent.IssueUpdated updated -> issue(updated);
            case ScmDomainEvent.IssueReopened ignored ->
                values("state", StoredWork.State.CLOSED.name(), StoredWork.State.OPEN.name());
            default -> List.of();
        };
    }

    private static List<ItemEventChange> heads(ScmDomainEvent.PullRequestSynchronized event) {
        var push = ScmEventIdentity.pushed(ScmEventIdentity.of(event));
        if (push == null) return unknown("head");
        String before = push.before();
        return List.of(
                before == null ? ItemEventChange.unknown("head", OLD) : ItemEventChange.value("head", OLD, before),
                ItemEventChange.value("head", NEW, push.after()));
    }

    /** A team is no person, so its row says only that a team was asked. */
    private static ItemEventChange reviewer(@Nullable Long person, Side side) {
        return person == null
                ? ItemEventChange.unknown("team", side)
                : ItemEventChange.person("reviewer", side, person);
    }

    private static List<ItemEventChange> texts(Set<String> fields) {
        var changes = new ArrayList<ItemEventChange>();
        if (fields.contains("title")) changes.addAll(unknown("title"));
        if (fields.contains("body")) changes.addAll(unknown("description"));
        if (fields.contains(ScmItemEvents.CLOSING_ISSUES_FIELD)) changes.addAll(unknown("closes"));
        return changes;
    }

    private static List<ItemEventChange> issue(ScmDomainEvent.IssueUpdated event) {
        var fields = event.changedFields();
        var changes = new ArrayList<>(texts(fields));
        var before = event.before();
        var now = event.issue();
        field(
                changes,
                fields,
                "state",
                "state",
                before,
                now,
                issue -> issue.state().name());
        field(changes, fields, "stateReason", "state_reason", before, now, IssueData::stateReason);
        field(changes, fields, "issueType", "type", before, now, IssueData::issueType);
        field(changes, fields, "milestone", "milestone", before, now, IssueData::milestone);
        if (fields.contains("relationships") && before != null) {
            only(before.labels(), now.labels())
                    .forEach(label -> changes.add(ItemEventChange.value("label", OLD, label)));
            only(now.labels(), before.labels())
                    .forEach(label -> changes.add(ItemEventChange.value("label", NEW, label)));
            only(before.assigneeIds(), now.assigneeIds())
                    .forEach(person -> changes.add(ItemEventChange.person("assignee", OLD, person)));
            only(now.assigneeIds(), before.assigneeIds())
                    .forEach(person -> changes.add(ItemEventChange.person("assignee", NEW, person)));
        }
        return changes;
    }

    private static void field(
            List<ItemEventChange> changes,
            Set<String> fields,
            String field,
            String word,
            @Nullable IssueData before,
            IssueData now,
            Function<IssueData, @Nullable String> value) {
        if (!fields.contains(field)) return;
        if (before == null) {
            changes.add(ItemEventChange.unknown(word, OLD));
            changes.addAll(values(word, null, value.apply(now)));
        } else if (!Objects.equals(value.apply(before), value.apply(now))) {
            changes.addAll(values(word, value.apply(before), value.apply(now)));
        }
    }

    /** A side that was empty has no change. */
    private static List<ItemEventChange> values(String word, @Nullable String before, @Nullable String now) {
        var changes = new ArrayList<ItemEventChange>();
        if (before != null) changes.add(ItemEventChange.value(word, OLD, before));
        if (now != null) changes.add(ItemEventChange.value(word, NEW, now));
        return changes;
    }

    private static List<ItemEventChange> unknown(String word) {
        return List.of(ItemEventChange.unknown(word, OLD), ItemEventChange.unknown(word, NEW));
    }

    private static <V> List<V> only(Collection<V> in, Collection<V> notIn) {
        var other = new HashSet<>(notIn);
        return in.stream().distinct().filter(value -> !other.contains(value)).toList();
    }
}
