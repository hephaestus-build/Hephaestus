import {
	AlertIcon,
	ArchiveIcon,
	BlockedIcon,
	CheckCircleFillIcon,
	CheckCircleIcon,
	CheckIcon,
	CircleIcon,
	CircleSlashIcon,
	ClockIcon,
	CommentDiscussionIcon,
	CommentIcon,
	DashIcon,
	DiscussionClosedIcon,
	DiscussionDuplicateIcon,
	DiscussionOutdatedIcon,
	DotFillIcon,
	DuplicateIcon,
	EyeIcon,
	FileDiffIcon,
	GitBranchIcon,
	GitMergeIcon,
	GitMergeQueueIcon,
	GitPullRequestIcon,
	GitPullRequestDraftIcon,
	GitPullRequestClosedIcon,
	IssueOpenedIcon,
	IssueClosedIcon,
	HourglassIcon,
	IssueDraftIcon,
	IssueReopenedIcon,
	LockIcon,
	MilestoneIcon,
	NoEntryIcon,
	PauseIcon,
	PencilIcon,
	PlayIcon,
	ProjectIcon,
	QuestionIcon,
	ReleaseIcon,
	RepoPushIcon,
	RocketIcon,
	ShieldCheckIcon,
	SkipIcon,
	StopwatchIcon,
	SyncIcon,
	TagIcon,
	TrashIcon,
	UnlockIcon,
	UnverifiedIcon,
	VerifiedIcon,
	XCircleFillIcon,
	XIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { CheckState, ReviewerState, ReviewDecision } from "@/api/types.gen";
import type { NativeState, Glyph } from "@/integrations/define-integration";
import s from "@/integrations/github/foundations/Primer.module.css";

export type GitHubSignal = NativeState & {
	noun?: "Pull request" | "Issue" | "Discussion";
	shape: "state" | "check" | "label" | "text";
};
export function signal(
	label: string,
	icon: Glyph,
	color: string | undefined,
	shape: GitHubSignal["shape"] = "text",
	noun?: GitHubSignal["noun"],
): GitHubSignal {
	return { label, icon, ink: cn(s.ink, color), shape, noun };
}

export const pulls = {
	OPEN: signal("Open", GitPullRequestIcon, s.green, "state", "Pull request"),
	DRAFT: signal("Draft", GitPullRequestDraftIcon, s.gray, "state", "Pull request"),
	CLOSED: signal("Closed", GitPullRequestClosedIcon, s.red, "state", "Pull request"),
	MERGED: signal("Merged", GitMergeIcon, s.purple, "state", "Pull request"),
};
export const issues = {
	OPEN: signal("Open", IssueOpenedIcon, s.green, "state", "Issue"),
	CLOSED: signal("Closed", IssueClosedIcon, s.purple, "state", "Issue"),
};

export const issueReasons = {
	COMPLETED: signal("Closed as completed", issues.CLOSED.icon, s.purple, "state", "Issue"),
	NOT_PLANNED: signal("Closed as not planned", SkipIcon, s.gray, "state", "Issue"),
	DUPLICATE: signal("Closed as a duplicate", DuplicateIcon, s.gray, "state", "Issue"),
	REOPENED: signal("Reopened", IssueReopenedIcon, s.green, "text", "Issue"),
};
export const planning = {
	BACKLOG: signal("Backlog", CircleIcon, s.gray, "label"),
	TODO: signal("Todo", CircleIcon, s.green, "label"),
	STARTED: signal("In progress", PlayIcon, s.amber, "label"),
	REVIEW: signal("In review", EyeIcon, s.blue, "label"),
	DONE: signal("Done", CheckCircleIcon, s.purple, "label"),
	NOT_PLANNED: signal("Not planned", SkipIcon, s.gray, "label"),
	DUPLICATE: signal("Duplicate", DuplicateIcon, s.gray, "label"),
};
export const discussion = {
	OPEN: signal("Open", CommentDiscussionIcon, s.green, "state", "Discussion"),
	ANSWERED: signal("Answered", CheckCircleFillIcon, s.green),
	UNANSWERED: signal("Unanswered", CommentDiscussionIcon, s.gray),
	RESOLVED: signal("Closed as resolved", DiscussionClosedIcon, s.purple, "state", "Discussion"),
	OUTDATED: signal("Closed as outdated", DiscussionOutdatedIcon, s.gray, "state", "Discussion"),
	DUPLICATE: signal("Closed as duplicate", DiscussionDuplicateIcon, s.gray, "state", "Discussion"),
};
export const conversation = {
	LOCKED: signal("Locked", LockIcon, s.gray, "label"),
	UNLOCKED: signal("Unlocked", UnlockIcon, s.gray),
	UNRESOLVED: signal("Unresolved", CommentIcon, s.gray),
	RESOLVED: signal("Resolved", CheckCircleIcon, s.green),
	OUTDATED: signal("Outdated", ClockIcon, s.amber, "label"),
	EDITED: signal("edited", PencilIcon, s.gray),
	DELETED: signal("Deleted", TrashIcon, s.gray),
};
export const reviewers = {
	REQUESTED: signal("Review requested", DotFillIcon, s.amber),
	CHANGES_REQUESTED: signal("Changes requested", FileDiffIcon, s.red),
	APPROVED: signal("Approved", CheckIcon, s.green),
	COMMENTED: signal("Commented", CommentIcon, s.gray),
} satisfies Record<ReviewerState, GitHubSignal>;
export const reviews = {
	...reviewers,
	PENDING: signal("Pending", ClockIcon, s.amber, "label"),
	DISMISSED: signal("Dismissed", CircleSlashIcon, s.gray),
};
export const decisions = {
	REVIEW_REQUIRED: signal("Review required", XCircleFillIcon, s.red, "check"),
	APPROVED: signal("Changes approved", CheckCircleFillIcon, s.green, "check"),
	CHANGES_REQUESTED: signal(reviewers.CHANGES_REQUESTED.label, XCircleFillIcon, s.red, "check"),
} satisfies Record<ReviewDecision, GitHubSignal>;

// GitHub reports the head rollup independently of individual check runs.
export const rollup = {
	PENDING: signal("Some checks haven’t completed yet", ClockIcon, s.amber, "check"),
	FAILURE: signal("Some checks were not successful", XCircleFillIcon, s.red, "check"),
	SUCCESS: signal("All checks have passed", CheckCircleFillIcon, s.green, "check"),
	CANCELLED: signal("Checks cancelled", CircleSlashIcon, s.gray, "check"),
	NONE: signal("No checks", DashIcon, s.gray),
} satisfies Record<Exclude<CheckState, "SKIPPED" | "NO_PIPELINE">, GitHubSignal>;

export const checks = {
	EXPECTED: signal("Expected", DotFillIcon, s.amber),
	REQUESTED: signal("Requested", HourglassIcon, s.gray),
	QUEUED: signal("Queued", ClockIcon, s.gray),
	PENDING: signal("Pending", DotFillIcon, s.amber),
	WAITING: signal("Waiting", PauseIcon, s.amber),
	IN_PROGRESS: signal("In progress", SyncIcon, s.amber),
	COMPLETED: signal("Completed", StopwatchIcon, s.gray),
	SUCCESS: signal("Success", CheckCircleFillIcon, s.green),
	NEUTRAL: signal("Neutral", DashIcon, s.gray),
	SKIPPED: signal("Skipped", SkipIcon, s.gray),
	CANCELLED: signal("Cancelled", CircleSlashIcon, s.gray),
	FAILURE: signal("Failure", XCircleFillIcon, s.red),
	ACTION_REQUIRED: signal("Action required", AlertIcon, s.amber),
	TIMED_OUT: signal("Timed out", StopwatchIcon, s.red),
	STALE: signal("Stale", HourglassIcon, s.gray),
};
export const suiteChecks = {
	...checks,
	STARTUP_FAILURE: signal("Startup failure", NoEntryIcon, s.red),
};
export const merge = {
	READY: signal("Ready for review", GitPullRequestIcon, s.green),
	AUTO: signal("Auto-merge enabled", GitMergeIcon, s.green),
	MANUAL: signal("Auto-merge disabled", GitMergeIcon, s.gray),
	BLOCKED: signal("Merging is blocked", BlockedIcon, s.red, "check"),
	DIRTY: signal("This branch has conflicts that must be resolved", AlertIcon, s.gray, "check"),
	BEHIND: signal("This branch is out-of-date with the base branch", RepoPushIcon, s.amber, "check"),
	CLEAN: signal("No conflicts with base branch", CheckCircleFillIcon, s.green, "check"),
	UNKNOWN: signal("Checking for ability to merge automatically…", SyncIcon, s.gray, "check"),
	UNSTABLE: signal("Unstable", AlertIcon, s.amber),
	HAS_HOOKS: signal("Pre-receive hooks", ShieldCheckIcon, s.gray),
	QUEUED: signal("Queued", GitMergeQueueIcon, s.amber, "state", "Pull request"),
	REMOVED: signal("Removed from the merge queue", CircleSlashIcon, s.gray),
};
export const queue = {
	QUEUED: merge.QUEUED,
	AWAITING_CHECKS: signal("Awaiting checks", ClockIcon, s.amber),
	MERGEABLE: signal("Mergeable", CheckIcon, s.green),
	UNMERGEABLE: signal("Unmergeable", XIcon, s.red),
	LOCKED: signal("Locked", LockIcon, s.gray),
};
export const deployments = {
	QUEUED: checks.QUEUED,
	WAITING: checks.WAITING,
	PENDING: checks.PENDING,
	IN_PROGRESS: checks.IN_PROGRESS,
	FAILURE: checks.FAILURE,
	SUCCESS: checks.SUCCESS,
	ERROR: signal("Error", AlertIcon, s.red),
	ACTIVE: signal("Active", RocketIcon, s.green, "label"),
	INACTIVE: signal("Inactive", CircleSlashIcon, s.gray, "label"),
	DESTROYED: signal("Destroyed", TrashIcon, s.gray),
	ABANDONED: signal("Abandoned", HourglassIcon, s.gray),
};
export const releases = {
	DRAFT: signal("Draft", PencilIcon, s.gray, "label"),
	PRERELEASE: signal("Pre-release", TagIcon, s.amber, "label"),
	PUBLISHED: signal("Published", ReleaseIcon, s.green),
	LATEST: signal("Latest", TagIcon, s.green, "label"),
};
export const signature = {
	VERIFIED: signal("Verified", VerifiedIcon, s.green, "label"),
	PARTIAL: signal("Partially verified", ShieldCheckIcon, s.amber, "label"),
	UNVERIFIED: signal("Unverified", UnverifiedIcon, s.gray, "label"),
};
export const project = {
	DRAFT: signal("Draft", IssueDraftIcon, s.gray, "state", "Issue"),
	ARCHIVED: signal("Archived", ArchiveIcon, s.gray, "label"),
	ITEM: signal("Project item", ProjectIcon, s.gray),
};
export const milestones = {
	OPEN: signal("Open", MilestoneIcon, s.green),
	CLOSED: signal("Closed", MilestoneIcon, s.purple),
};
export const branch = {
	DEFAULT: signal("Default", GitBranchIcon, s.gray, "label"),
	PROTECTED: signal("Protected", ShieldCheckIcon, s.gray, "label"),
	DELETED: signal("Deleted", TrashIcon, s.gray),
	RESTORED: signal("Restored", GitBranchIcon, s.green),
};
export const unseen = signal("State unknown", QuestionIcon, s.gray);
