package de.tum.cit.aet.hephaestus.work.scm.github.common;

import java.util.Locale;
import org.springframework.modulith.NamedInterface;

/**
 * The actions of the GitHub events about work items, repositories and people. Each event has its own enum, and an
 * unknown action becomes {@code UNKNOWN}. {@code GitHubInstallationAction} has the actions of an App installation.
 */
@NamedInterface(name = "github-common", propagate = false)
public sealed interface GitHubEventAction {
    /** The action as the payload names it. */
    String value();

    enum Repository implements GitHubEventAction {
        CREATED,
        DELETED,
        EDITED,
        ARCHIVED,
        UNARCHIVED,
        RENAMED,
        TRANSFERRED,
        PRIVATIZED,
        PUBLICIZED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Repository fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "deleted" -> DELETED;
                case "edited" -> EDITED;
                case "archived" -> ARCHIVED;
                case "unarchived" -> UNARCHIVED;
                case "renamed" -> RENAMED;
                case "transferred" -> TRANSFERRED;
                case "privatized" -> PRIVATIZED;
                case "publicized" -> PUBLICIZED;
                default -> UNKNOWN;
            };
        }
    }

    enum Issue implements GitHubEventAction {
        OPENED,
        CLOSED,
        REOPENED,
        EDITED,
        DELETED,
        LABELED,
        UNLABELED,
        ASSIGNED,
        UNASSIGNED,
        MILESTONED,
        DEMILESTONED,
        PINNED,
        UNPINNED,
        LOCKED,
        UNLOCKED,
        TRANSFERRED,
        TYPED,
        UNTYPED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Issue fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "opened" -> OPENED;
                case "closed" -> CLOSED;
                case "reopened" -> REOPENED;
                case "edited" -> EDITED;
                case "deleted" -> DELETED;
                case "labeled" -> LABELED;
                case "unlabeled" -> UNLABELED;
                case "assigned" -> ASSIGNED;
                case "unassigned" -> UNASSIGNED;
                case "milestoned" -> MILESTONED;
                case "demilestoned" -> DEMILESTONED;
                case "pinned" -> PINNED;
                case "unpinned" -> UNPINNED;
                case "locked" -> LOCKED;
                case "unlocked" -> UNLOCKED;
                case "transferred" -> TRANSFERRED;
                case "typed" -> TYPED;
                case "untyped" -> UNTYPED;
                default -> UNKNOWN;
            };
        }
    }

    enum PullRequest implements GitHubEventAction {
        OPENED,
        CLOSED,
        REOPENED,
        EDITED,
        LABELED,
        UNLABELED,
        ASSIGNED,
        UNASSIGNED,
        MILESTONED,
        DEMILESTONED,
        READY_FOR_REVIEW,
        CONVERTED_TO_DRAFT,
        SYNCHRONIZE,
        REVIEW_REQUESTED,
        REVIEW_REQUEST_REMOVED,
        AUTO_MERGE_ENABLED,
        AUTO_MERGE_DISABLED,
        ENQUEUED,
        DEQUEUED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static PullRequest fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "opened" -> OPENED;
                case "closed" -> CLOSED;
                case "reopened" -> REOPENED;
                case "edited" -> EDITED;
                case "labeled" -> LABELED;
                case "unlabeled" -> UNLABELED;
                case "assigned" -> ASSIGNED;
                case "unassigned" -> UNASSIGNED;
                case "milestoned" -> MILESTONED;
                case "demilestoned" -> DEMILESTONED;
                case "ready_for_review" -> READY_FOR_REVIEW;
                case "converted_to_draft" -> CONVERTED_TO_DRAFT;
                case "synchronize" -> SYNCHRONIZE;
                case "review_requested" -> REVIEW_REQUESTED;
                case "review_request_removed" -> REVIEW_REQUEST_REMOVED;
                case "auto_merge_enabled" -> AUTO_MERGE_ENABLED;
                case "auto_merge_disabled" -> AUTO_MERGE_DISABLED;
                case "enqueued" -> ENQUEUED;
                case "dequeued" -> DEQUEUED;
                default -> UNKNOWN;
            };
        }
    }

    enum PullRequestReview implements GitHubEventAction {
        SUBMITTED,
        EDITED,
        DISMISSED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static PullRequestReview fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "submitted" -> SUBMITTED;
                case "edited" -> EDITED;
                case "dismissed" -> DISMISSED;
                default -> UNKNOWN;
            };
        }
    }

    enum PullRequestReviewComment implements GitHubEventAction {
        CREATED,
        EDITED,
        DELETED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static PullRequestReviewComment fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "edited" -> EDITED;
                case "deleted" -> DELETED;
                default -> UNKNOWN;
            };
        }
    }

    enum PullRequestReviewThread implements GitHubEventAction {
        RESOLVED,
        UNRESOLVED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static PullRequestReviewThread fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "resolved" -> RESOLVED;
                case "unresolved" -> UNRESOLVED;
                default -> UNKNOWN;
            };
        }
    }

    @NamedInterface(name = "github-common", propagate = false)
    enum IssueComment implements GitHubEventAction {
        CREATED,
        EDITED,
        DELETED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static IssueComment fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "edited" -> EDITED;
                case "deleted" -> DELETED;
                default -> UNKNOWN;
            };
        }
    }

    enum Label implements GitHubEventAction {
        CREATED,
        EDITED,
        DELETED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Label fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "edited" -> EDITED;
                case "deleted" -> DELETED;
                default -> UNKNOWN;
            };
        }
    }

    enum Milestone implements GitHubEventAction {
        CREATED,
        CLOSED,
        OPENED,
        EDITED,
        DELETED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Milestone fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "closed" -> CLOSED;
                case "opened" -> OPENED;
                case "edited" -> EDITED;
                case "deleted" -> DELETED;
                default -> UNKNOWN;
            };
        }
    }

    enum Organization implements GitHubEventAction {
        MEMBER_ADDED,
        MEMBER_REMOVED,
        RENAMED,
        DELETED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Organization fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "member_added" -> MEMBER_ADDED;
                case "member_removed" -> MEMBER_REMOVED;
                case "renamed" -> RENAMED;
                case "deleted" -> DELETED;
                default -> UNKNOWN;
            };
        }
    }

    enum Team implements GitHubEventAction {
        CREATED,
        DELETED,
        EDITED,
        ADDED_TO_REPOSITORY,
        REMOVED_FROM_REPOSITORY,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Team fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "deleted" -> DELETED;
                case "edited" -> EDITED;
                case "added_to_repository" -> ADDED_TO_REPOSITORY;
                case "removed_from_repository" -> REMOVED_FROM_REPOSITORY;
                default -> UNKNOWN;
            };
        }
    }

    enum Membership implements GitHubEventAction {
        ADDED,
        REMOVED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Membership fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "added" -> ADDED;
                case "removed" -> REMOVED;
                default -> UNKNOWN;
            };
        }
    }

    enum Member implements GitHubEventAction {
        ADDED,
        REMOVED,
        EDITED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Member fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "added" -> ADDED;
                case "removed" -> REMOVED;
                case "edited" -> EDITED;
                default -> UNKNOWN;
            };
        }
    }

    enum SubIssue implements GitHubEventAction {
        SUB_ISSUE_ADDED,
        SUB_ISSUE_REMOVED,
        PARENT_ISSUE_ADDED,
        PARENT_ISSUE_REMOVED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static SubIssue fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "sub_issue_added" -> SUB_ISSUE_ADDED;
                case "sub_issue_removed" -> SUB_ISSUE_REMOVED;
                case "parent_issue_added" -> PARENT_ISSUE_ADDED;
                case "parent_issue_removed" -> PARENT_ISSUE_REMOVED;
                default -> UNKNOWN;
            };
        }

        public boolean isAdded() {
            return this == SUB_ISSUE_ADDED || this == PARENT_ISSUE_ADDED;
        }

        public boolean isRemoved() {
            return this == SUB_ISSUE_REMOVED || this == PARENT_ISSUE_REMOVED;
        }
    }

    enum IssueDependency implements GitHubEventAction {
        BLOCKED_BY_ADDED,
        BLOCKED_BY_REMOVED,
        BLOCKING_ADDED,
        BLOCKING_REMOVED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static IssueDependency fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "blocked_by_added" -> BLOCKED_BY_ADDED;
                case "blocked_by_removed" -> BLOCKED_BY_REMOVED;
                case "blocking_added" -> BLOCKING_ADDED;
                case "blocking_removed" -> BLOCKING_REMOVED;
                default -> UNKNOWN;
            };
        }

        public boolean isAdded() {
            return this == BLOCKED_BY_ADDED || this == BLOCKING_ADDED;
        }
    }

    enum CheckSuite implements GitHubEventAction {
        COMPLETED,
        REQUESTED,
        REREQUESTED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static CheckSuite fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "completed" -> COMPLETED;
                case "requested" -> REQUESTED;
                case "rerequested" -> REREQUESTED;
                default -> UNKNOWN;
            };
        }
    }

    enum Status implements GitHubEventAction {
        REPORTED;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    enum Push implements GitHubEventAction {
        PUSHED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Push fromString(String action) {
            // Push events don't have an action field, so any value maps to PUSHED
            return PUSHED;
        }
    }
}
