import {
	CommentIcon,
	PencilIcon,
	LinkIcon,
	EyeIcon,
	BugIcon,
	LightBulbIcon,
	GitPullRequestIcon,
	IssueOpenedIcon,
	RepoIcon,
	GitBranchIcon,
	GitCommitIcon,
	ChecklistIcon,
	PeopleIcon,
	CodeReviewIcon,
	FileCodeIcon,
	PersonIcon,
	TagIcon,
	MilestoneIcon,
	GitMergeQueueIcon,
	ProjectIcon,
	WorkflowIcon,
	AppsIcon,
	OrganizationIcon,
	RocketIcon,
	ReleaseIcon,
	IssueTracksIcon,
	HubotIcon,
	CommentDiscussionIcon,
} from "@primer/octicons-react";
import { createElement, lazy } from "react";
import { nativeViews, type Glyph, type Artwork } from "@/integrations/define-integration";
import {
	checks,
	suiteChecks,
	issueReasons,
	merge,
	signature,
	branch,
	releases,
	queue,
	conversation,
	decisions,
	deployments,
	discussion,
	issues,
	milestones,
	pulls,
	reviews,
	rollup,
	type GitHubSignal,
} from "@/integrations/github/components/states";
import { filePart } from "@/integrations/items/file-part";
import { tool } from "./tool";

const kinds = new Map<string, Glyph>([
	["github.pull_request", GitPullRequestIcon],
	["github.issue", IssueOpenedIcon],
	["github.repository", RepoIcon],
	["github.pull_request_review", CodeReviewIcon],
	["scm.comment", CommentIcon],
	["comment", CommentIcon],
	["branch", GitBranchIcon],
	["scm.snippet", FileCodeIcon],
	["scm.discussion", CommentDiscussionIcon],
	["scm.file", FileCodeIcon],
	["scm.branch", GitBranchIcon],
	["scm.commit", GitCommitIcon],
	["scm.label", TagIcon],
	["scm.check", ChecklistIcon],
	["scm.check_run", ChecklistIcon],
	["person", PersonIcon],
	["team", PeopleIcon],
	["account", PersonIcon],

	["scm.milestone", MilestoneIcon],
	["scm.merge_queue", GitMergeQueueIcon],
	["github.project", ProjectIcon],
	["scm.workflow_run", WorkflowIcon],
	["scm.deployment", RocketIcon],
	["scm.release", ReleaseIcon],
	["scm.sub_issue", IssueTracksIcon],
	["scm.check_rollup", ChecklistIcon],
	["scm.review_decision", CodeReviewIcon],
	["scm.pull_request_review_thread", CommentDiscussionIcon],
	["scm.pull_request_review_comment", CommentIcon],
	["scm.issue_comment", CommentIcon],
	["scm.tag", TagIcon],
	["scm.check_suite", ChecklistIcon],
	["check", ChecklistIcon],
	["app", AppsIcon],
	["bot", HubotIcon],
	["organization", OrganizationIcon],
	["scm.organization", OrganizationIcon],
	["scm.account", PersonIcon],
	["scm.team", PeopleIcon],
	["monitor", RepoIcon],
	["scm.bug", BugIcon],
	["scm.idea", LightBulbIcon],
	["github.pull_request.opened", pulls.OPEN.icon],
	["github.pull_request.ready", EyeIcon],
	["github.pull_request.synchronized", GitCommitIcon],
	["github.pull_request.checks_completed", ChecklistIcon],
	["github.pull_request.edited", PencilIcon],
	["github.pull_request.linked_issue_updated", LinkIcon],
	["github.pull_request.merged", pulls.MERGED.icon],
	["github.pull_request.closed", pulls.CLOSED.icon],
	["github.pull_request_review.submitted", CodeReviewIcon],
	["github.issue.opened", issues.OPEN.icon],
	["github.issue.updated", PencilIcon],
	["github.issue.closed", issues.CLOSED.icon],
]);
const commentStates = {
	EDITED: { ...conversation.EDITED, icon: CommentIcon },
	DELETED: conversation.DELETED,
};
const issueStates = { ...issues, ...issueReasons };
const states = new Map<string, Readonly<Record<string, GitHubSignal>>>([
	["github.pull_request", { ...pulls, QUEUED: merge.QUEUED }],
	["github.issue", issueStates],
	["scm.sub_issue", issueStates],
	["scm.comment", commentStates],
	["comment", commentStates],
	["scm.issue_comment", commentStates],
	["scm.pull_request_review_comment", commentStates],
	["scm.pull_request_review_thread", conversation],
	["scm.branch", branch],
	["branch", branch],
	["scm.release", releases],
	["scm.commit", signature],
	["scm.merge_queue", queue],
	["scm.check_run", checks],
	["scm.check_suite", suiteChecks],
	["scm.check", checks],
	["check", checks],
	["scm.check_rollup", rollup],
	["github.pull_request_review", reviews],
	["scm.review_decision", decisions],
	["scm.workflow_run", checks],
	["scm.deployment", deployments],
	["scm.discussion", discussion],
	["scm.milestone", milestones],
]);
const WorkPage = lazy(async () => {
	const content = await import("./components/WorkPage");
	return { default: content.WorkPage };
});
const WorkPart = lazy(async () => {
	const content = await import("./components/WorkPage");
	return { default: content.WorkPart };
});

export const adapter = {
	workSummary: lazy(async () => {
		const { WorkSummary } = await import("./components/WorkSummary");
		return { default: WorkSummary };
	}),
	workDetail({ github }) {
		if (!github) {
			return;
		}
		return {
			shownCommit: github.headSha,
			discussions: github.discussions,
			work: github.work,
			renderItem: (parts) => createElement(WorkPage, { detail: github, ...parts }),
			renderPart: (anchor, { review }) =>
				filePart(anchor, github.work.type === "PULL_REQUEST" ? github.changes : undefined) &&
				createElement(WorkPart, { detail: github, anchor, review }),
		};
	},
	...tool,
	...nativeViews(async () => import("@/integrations/github/components/Preview")),
	namesByLogin: true,

	kind(kind: string, traits?: readonly { code: string }[]) {
		return kind === "github.pull_request" && traits?.some((t) => t.code === "DRAFT") === true
			? pulls.DRAFT.icon
			: kinds.get(kind);
	},
	state(kind, state): GitHubSignal | undefined {
		const known = states.get(kind);
		return known && Object.hasOwn(known, state) ? known[state] : undefined;
	},
} satisfies Artwork;
