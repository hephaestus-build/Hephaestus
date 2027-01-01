package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition.Signal;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import java.util.Map;
import java.util.Set;

public final class ScmItemEvents {
    public static final ItemKind PULL_REQUEST = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
    public static final ItemKind PULL_REQUEST_REVIEW = new ItemKind(ItemKind.GITHUB_PULL_REQUEST_REVIEW);
    public static final ItemKind ISSUE = new ItemKind(ItemKind.GITHUB_ISSUE);
    public static final ItemKind REPOSITORY = new ItemKind(ItemKind.GITHUB_REPOSITORY);
    public static final ItemKind PROJECT = new ItemKind(ItemKind.GITLAB_PROJECT);
    public static final ItemKind WORK_ITEM = new ItemKind(ItemKind.GITLAB_WORK_ITEM);
    public static final ItemKind MERGE_REQUEST = new ItemKind(ItemKind.GITLAB_MERGE_REQUEST);
    public static final Set<ItemKind> ALL =
            Set.of(ISSUE, PULL_REQUEST, PULL_REQUEST_REVIEW, REPOSITORY, PROJECT, WORK_ITEM, MERGE_REQUEST);
    /** The kinds that are a change, so a problem can have an introduced or worsened basis. */
    public static final Set<ItemKind> CHANGES = Set.of(PULL_REQUEST, PULL_REQUEST_REVIEW, MERGE_REQUEST);

    public static final ItemEventName PULL_REQUEST_OPENED = new ItemEventName("github.pull_request.opened");
    public static final ItemEventName PULL_REQUEST_READY = new ItemEventName("github.pull_request.ready");
    public static final ItemEventName PULL_REQUEST_SYNCHRONIZED = new ItemEventName("github.pull_request.synchronized");
    public static final ItemEventName PULL_REQUEST_CHANGED = new ItemEventName("github.pull_request.changed");
    public static final ItemEventName PULL_REQUEST_EDITED = new ItemEventName("github.pull_request.edited");
    public static final ItemEventName PULL_REQUEST_CHECKS_COMPLETED =
            new ItemEventName("github.pull_request.checks_completed");
    public static final ItemEventName PULL_REQUEST_LINKED_ISSUE_UPDATED =
            new ItemEventName("github.pull_request.linked_issue_updated");
    public static final ItemEventName PULL_REQUEST_REVIEW_SUBMITTED =
            new ItemEventName("github.pull_request_review.submitted");
    public static final ItemEventName PULL_REQUEST_MERGED = new ItemEventName("github.pull_request.merged");
    public static final ItemEventName PULL_REQUEST_CLOSED = new ItemEventName("github.pull_request.closed");
    public static final ItemEventName PULL_REQUEST_REVIEW_REQUESTED =
            new ItemEventName("github.pull_request.review_requested");
    public static final ItemEventName PULL_REQUEST_REQUEST_REMOVED =
            new ItemEventName("github.pull_request.request_removed");
    public static final ItemEventName ISSUE_OPENED = new ItemEventName("github.issue.opened");
    public static final ItemEventName ISSUE_UPDATED = new ItemEventName("github.issue.updated");
    public static final ItemEventName ISSUE_CLOSED = new ItemEventName("github.issue.closed");
    public static final ItemEventName ISSUE_DELETED = new ItemEventName("github.issue.deleted");
    public static final ItemEventName MERGE_REQUEST_OPENED = new ItemEventName("gitlab.merge_request.opened");
    public static final ItemEventName MERGE_REQUEST_READY = new ItemEventName("gitlab.merge_request.ready");
    public static final ItemEventName MERGE_REQUEST_SYNCHRONIZED =
            new ItemEventName("gitlab.merge_request.synchronized");
    public static final ItemEventName MERGE_REQUEST_CHANGED = new ItemEventName("gitlab.merge_request.changed");
    public static final ItemEventName MERGE_REQUEST_EDITED = new ItemEventName("gitlab.merge_request.edited");
    public static final ItemEventName MERGE_REQUEST_LINKED_ISSUE_UPDATED =
            new ItemEventName("gitlab.merge_request.linked_issue_updated");
    public static final ItemEventName MERGE_REQUEST_MERGED = new ItemEventName("gitlab.merge_request.merged");
    public static final ItemEventName MERGE_REQUEST_CLOSED = new ItemEventName("gitlab.merge_request.closed");
    public static final ItemEventName MERGE_REQUEST_REVIEW_REQUESTED =
            new ItemEventName("gitlab.merge_request.review_requested");
    public static final ItemEventName MERGE_REQUEST_REQUEST_REMOVED =
            new ItemEventName("gitlab.merge_request.request_removed");
    public static final ItemEventName WORK_ITEM_OPENED = new ItemEventName("gitlab.work_item.opened");
    public static final ItemEventName WORK_ITEM_UPDATED = new ItemEventName("gitlab.work_item.updated");
    public static final ItemEventName WORK_ITEM_CLOSED = new ItemEventName("gitlab.work_item.closed");
    public static final ItemEventName WORK_ITEM_DELETED = new ItemEventName("gitlab.work_item.deleted");

    public static final String ISSUE_DISCUSSION_FIELD = "discussion";
    public static final String ISSUE_PROGRESS_FIELD = "subIssues";
    public static final String CLOSING_ISSUES_FIELD = "closingIssues";
    public static final Set<String> REVIEWABLE_ISSUE_FIELDS = Set.of(
            "title",
            "body",
            "state",
            "stateReason",
            "issueType",
            "milestone",
            "relationships",
            ISSUE_DISCUSSION_FIELD,
            ISSUE_PROGRESS_FIELD);
    public static final Set<String> LINKED_ISSUE_MATERIAL_FIELDS =
            Set.of("title", "body", "state", "createdAt", "closedAt");
    public static final Set<String> LINKED_PULL_REQUEST_MATERIAL_FIELDS = Set.of("title", "body", CLOSING_ISSUES_FIELD);

    private static final Set<ItemEventName> MILESTONES = Set.of(
            PULL_REQUEST_OPENED,
            PULL_REQUEST_READY,
            ISSUE_OPENED,
            MERGE_REQUEST_OPENED,
            MERGE_REQUEST_READY,
            WORK_ITEM_OPENED);
    /** Who waits for whom changed, and the work did not. No practice starts on them. */
    public static final Set<ItemEventName> REVIEW_REQUESTS = Set.of(
            PULL_REQUEST_REVIEW_REQUESTED,
            PULL_REQUEST_REQUEST_REMOVED,
            MERGE_REQUEST_REVIEW_REQUESTED,
            MERGE_REQUEST_REQUEST_REMOVED);

    // An outcome or a reviewer's own review is its own moment: a later push never joins it.
    private static final Set<ItemEventName> AT_ONCE = Set.of(
            PULL_REQUEST_MERGED,
            PULL_REQUEST_CLOSED,
            PULL_REQUEST_REVIEW_SUBMITTED,
            ISSUE_CLOSED,
            ISSUE_DELETED,
            MERGE_REQUEST_MERGED,
            MERGE_REQUEST_CLOSED,
            WORK_ITEM_CLOSED,
            WORK_ITEM_DELETED);

    private static final Map<ItemEventName, Signal> SIGNALS = Map.ofEntries(
            Map.entry(PULL_REQUEST_OPENED, Signal.OPENED), Map.entry(MERGE_REQUEST_OPENED, Signal.OPENED),
            Map.entry(ISSUE_OPENED, Signal.OPENED), Map.entry(WORK_ITEM_OPENED, Signal.OPENED),
            Map.entry(PULL_REQUEST_READY, Signal.READY), Map.entry(MERGE_REQUEST_READY, Signal.READY),
            Map.entry(PULL_REQUEST_SYNCHRONIZED, Signal.VERSION), Map.entry(MERGE_REQUEST_SYNCHRONIZED, Signal.VERSION),
            Map.entry(ISSUE_UPDATED, Signal.VERSION), Map.entry(WORK_ITEM_UPDATED, Signal.VERSION),
            Map.entry(PULL_REQUEST_CLOSED, Signal.CLOSED), Map.entry(MERGE_REQUEST_CLOSED, Signal.CLOSED),
            Map.entry(ISSUE_CLOSED, Signal.CLOSED), Map.entry(WORK_ITEM_CLOSED, Signal.CLOSED),
            Map.entry(PULL_REQUEST_MERGED, Signal.MERGED), Map.entry(MERGE_REQUEST_MERGED, Signal.MERGED));

    public static ItemEventDefinition declare(ItemEventName name, String label, boolean recommended, boolean bindable) {
        ItemVersionScheme scheme =
                name.kind().isChange() ? ItemVersionScheme.HEAD_COMMIT : ItemVersionScheme.CONTENT_DIGEST;
        return new ItemEventDefinition(
                name,
                label,
                ItemEventDefinition.Trigger.PROVIDER,
                scheme,
                recommended,
                bindable,
                occasion(name),
                SIGNALS.getOrDefault(name, Signal.OTHER),
                !repeats(name));
    }

    /** Runs of one commit can end again, and one commit can have a request for each reviewer. */
    private static boolean repeats(ItemEventName name) {
        return name.equals(PULL_REQUEST_CHECKS_COMPLETED) || REVIEW_REQUESTS.contains(name);
    }

    private static OccasionKind occasion(ItemEventName name) {
        if (MILESTONES.contains(name)) return OccasionKind.MILESTONE;
        return AT_ONCE.contains(name) || REVIEW_REQUESTS.contains(name)
                ? OccasionKind.IMMEDIATE
                : OccasionKind.CONTINUING;
    }

    private ScmItemEvents() {}
}
