package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import java.util.Set;

public final class ScmItemEvents {
    public static final ItemKind PULL_REQUEST = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
    public static final ItemKind ISSUE = new ItemKind(ItemKind.GITHUB_ISSUE);
    public static final ItemKind REPOSITORY = new ItemKind(ItemKind.GITHUB_REPOSITORY);
    public static final ItemKind PROJECT = new ItemKind(ItemKind.GITLAB_PROJECT);
    public static final ItemKind WORK_ITEM = new ItemKind(ItemKind.GITLAB_WORK_ITEM);
    public static final ItemKind MERGE_REQUEST = new ItemKind(ItemKind.GITLAB_MERGE_REQUEST);
    public static final Set<ItemKind> ALL = Set.of(ISSUE, PULL_REQUEST, REPOSITORY, PROJECT, WORK_ITEM, MERGE_REQUEST);
    /** The kinds that are a change, so a problem can have an introduced or worsened basis. */
    public static final Set<ItemKind> CHANGES = Set.of(PULL_REQUEST, MERGE_REQUEST);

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
    public static final Set<String> LINKED_PULL_REQUEST_MATERIAL_FIELDS = Set.of("title", "body", CLOSING_ISSUES_FIELD);

    private ScmItemEvents() {}
}
