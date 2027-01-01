import {
	ArrowRightIcon,
	BlockedIcon,
	CommentIcon,
	GitBranchIcon,
	GitCommitIcon,
	GitPullRequestIcon,
	LockupGithubIcon,
	LogoGithubIcon,
	RepoIcon,
	ShieldCheckIcon,
	StarFillIcon,
	TagIcon,
	WorkflowIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type {
	Availability,
	Board,
	Piece,
	Register,
	Section,
} from "@/domain/integrations/contract/define-integration";
import { adapter } from "@/integrations/github/integration";
import { GitHubIssueType } from "@/integrations/github/items/issue/IssueType";
import { additional } from "./additional";
import * as f from "./fixtures";
import { metrics } from "./metrics";

import { GitHubComment, GitHubReactions } from "@/integrations/github/components/Comment";
import {
	GitHubDiff,
	GitHubDiffStat,
	GitHubLog,
	GitHubReviewThread,
} from "@/integrations/github/components/Diff";
import {
	GitHubAvatar,
	GitHubAvatars,
	GitHubIdentity,
	type GitHubActor,
} from "@/integrations/github/components/Identity";
import { GitHubConversation } from "@/integrations/github/items/pull-request/Conversation";
import {
	GitHubCheckRun,
	GitHubDeployment,
	GitHubMergeBox,
	GitHubQueue,
	GitHubReviewers,
	GitHubWorkflow,
} from "@/integrations/github/items/pull-request/MergeBox";

import { Mark } from "@/integrations/github/components/Mark";
import { NativePreview, NativeEvidence } from "@/integrations/github/components/Preview";
import { GitHubReference, type GitHubPlace } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import { checks, reviewers, issues, pulls } from "@/integrations/github/components/states";
import {
	GitHubChecklist,
	GitHubDiscussion,
	GitHubIssueCard,
	GitHubLabels,
	GitHubMilestone,
	GitHubProject,
	GitHubProjectCard,
	GitHubRelease,
	GitHubSubIssues,
} from "@/integrations/github/examples/Planning";
import {
	type actions,
	GitHubEvent,
	GitHubTimeline,
	type GitHubEventData,
} from "@/integrations/github/items/pull-request/Timeline";
import {
	GitHubHeading,
	GitHubHovercard,
	GitHubPullHeader,
	GitHubWorkRow,
} from "@/integrations/github/items/pull-request/Work";
import {
	GitHubBranchHistory,
	GitHubBranchRow,
	GitHubCommit,
	GitHubFiles,
	GitHubInbox,
	GitHubRepository,
} from "@/integrations/github/items/repository/Repository";
import { available, example, id, needed, sources as src } from "./sources";
import { flows, lifecycle } from "./transitions";
import s from "./Primer.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

function tile(
	section: Section,
	n: number,
	label: string,
	source: string,
	availability: Availability,
	render: Piece["render"],
	options: Pick<Piece, "wide" | "note" | "compare"> = {},
): Piece {
	return { section, id: id(n), label, source, availability, render, ...options };
}

const wide = { wide: true };
const work = available(
	"WorkItemDTO.type, title, number, state, isDraft and repository.nameWithOwner",
);
const actors = available("UserInfoDTO.login and avatarUrl");
const labels = available("RepositoryInfoDTO.labels[].name and color on repository reads");
const changes = needed("PullRequest.files, additions and deletions");
const checkRuns = needed("CheckRun.name, status, conclusion, times and required checks");
const threads = needed(
	"PullRequestReviewThread.path, diffSide, line, comments, isResolved and isOutdated",
);
const roles = needed("Author association and role on this work");
const richer = needed("PullRequest.headRefName, baseRefName, commits, files and comments");
const sub = needed("Issue.subIssues, stateReason and issueType");
const issueTypes = needed("Issue.issueType.name and color");
const commit = {
	sha: "8e9176a",
	when: "5 hours ago",
	subject: "Start the new day at exactly 03:00",
	authors: [f.author, f.reviewer],
	signature: "VERIFIED",
} as const;
const deploy = {
	actor: f.bot,
	environment: "production",
	sha: "f138f4a",
	branch: "main",
	when: "38 minutes ago",
	state: "ACTIVE",
} as const;
const release = {
	title: "Winter timetable",
	tag: "v2.8.0",
	state: "LATEST",
	actor: f.maintainer,
	sha: "f138f4a",
	notes: [
		"Keep late ferries on the board after midnight (#324).",
		"Explain overnight departures in the printed guide (#305).",
	],
	assets: ["timetable.csv", "Source code (zip)", "Source code (tar.gz)"],
} as const;
const milestone = {
	name: "Winter timetable",
	state: "OPEN",
	open: 5,
	closed: 9,
	due: "next Friday",
} as const;
const topic = {
	category: "Q&A",
	number: 302,
	title: "Which day owns the 00:20 ferry?",
	upvotes: 12,
	question: {
		author: f.reviewer,
		when: "last week",
		body: "The paper timetable lists it on Monday. What should the board show after midnight?",
	},
	answer: {
		author: { ...f.maintainer, role: "Member" },
		when: "last week",
		body: "Keep the boat on Monday’s service until 03:00. The board should show the next departure even when its service day was yesterday.",
	},
	markedBy: f.reviewer.login,
} as const;
const queue = [
	{
		number: 322,
		title: "Correct the North Pier stop code",
		position: 1,
		state: "MERGEABLE",
		groupSha: "d4e110a",
		actor: f.reviewer,
		when: "3 hours ago",
		head: "north-pier-code",
	},
	{
		number: 324,
		title: f.pull.title,
		position: 2,
		state: "AWAITING_CHECKS",
		groupSha: "42ee394",
		actor: f.maintainer,
		when: "2 hours ago",
		head: f.pull.head,
		runs: [{ name: "CI / timetable", state: "IN_PROGRESS", required: true }],
	},
	{
		number: 326,
		title: "Refresh the coastal route map",
		position: 3,
		state: "QUEUED",
		actor: f.author,
		when: "10 minutes ago",
		head: "coastal-map",
	},
] as const;

const brand = [
	tile("brand", 1, "Invertocat", src.brand, example, (r) => (
		<span className={cn(s.base, s.group)}>
			<Mark size={r === "native" ? metrics.portrait : metrics.avatar} aria-hidden />
			<span className="sr-only">GitHub</span>
		</span>
	)),
	tile("brand", 2, "GitHub wordmark", src.brand, example, (r) => (
		<LogoGithubIcon
			className={s.mark}
			size={r === "native" ? metrics.large : metrics.icon}
			aria-label="GitHub"
		/>
	)),
	tile("brand", 3, "Wordmark lockup", src.brand, example, (r) => (
		<LockupGithubIcon
			className={s.mark}
			size={r === "native" ? metrics.large : metrics.icon}
			aria-label="GitHub"
		/>
	)),
	tile("brand", 4, "Octicons", src.icons, example, () => (
		<div className={cn(s.base, s.group)}>
			{[metrics.small, metrics.icon, metrics.avatar, metrics.inline, metrics.large].map((size) => (
				<span key={size} className={s.line}>
					<GitPullRequestIcon size={size} />
					<small>{size} px</small>
				</span>
			))}
		</div>
	)),
	tile("brand", 5, "Typography", src.type, example, (r) => (
		<div className={cn(s.base, s.stack)}>
			<GitHubHeading work={{ title: "Night service", reference: "#324" }} register={r} />
			<span>Keep late ferries on the board</span>
			<small className={s.muted}>Updated 38 minutes ago</small>
			<code>src/service-day.ts</code>
		</div>
	)),
	tile(
		"brand",
		6,
		"StateLabel",
		src.state,
		example,
		(r) => (
			<div className={cn(s.base, s.group)}>
				{[pulls.OPEN, pulls.DRAFT, pulls.CLOSED, pulls.MERGED].map((state) => (
					<State key={state.label} state={state} register={r} />
				))}
			</div>
		),
		{ ...wide, note: "Primer uses a 16 px line with 8 px above and below it." },
	),
	tile("brand", 7, "Avatar", src.avatar, example, () => (
		<div className={cn(s.base, s.group)}>
			{[metrics.icon, metrics.avatar, metrics.inline, metrics.large, metrics.portrait].map((n) => (
				<GitHubAvatar key={n} actor={f.author} size={n} />
			))}
			<GitHubAvatar actor={f.team} size={metrics.large} />
			<span className="sr-only">Personal and team avatars</span>
		</div>
	)),
	tile("brand", 8, "Octicons in context", src.icons, example, (r) => (
		<div className={cn(s.base, s.group)}>
			{[
				RepoIcon,
				GitBranchIcon,
				GitCommitIcon,
				CommentIcon,
				WorkflowIcon,
				ShieldCheckIcon,
				TagIcon,
				StarFillIcon,
			].map((Icon, index) => (
				<Icon key={index} size={r === "compact" ? metrics.compact : metrics.avatar} />
			))}
		</div>
	)),
] satisfies Piece[];

const kinds = [
	tile(
		"kinds",
		10,
		"Pull request",
		src.pull,
		work,
		(r) => (
			<GitHubHeading
				work={{
					title: f.pull.title,
					reference: "#324",
					state: pulls.OPEN,
					repository: f.repository,
				}}
				register={r}
			/>
		),
		wide,
	),
	tile(
		"kinds",
		11,
		"Issue",
		src.issue,
		work,
		(r) => (
			<GitHubHeading
				work={{
					title: f.issue.title,
					reference: "#317",
					state: issues.OPEN,
					repository: f.repository,
				}}
				register={r}
			/>
		),
		wide,
	),
	tile("kinds", 12, "Bug", src.types, issueTypes, () => <GitHubIssueType type={f.types.bug} />),
	tile("kinds", 13, "Task", src.types, issueTypes, () => <GitHubIssueType type={f.types.task} />),
	tile("kinds", 14, "Feature", src.types, issueTypes, () => (
		<GitHubIssueType type={f.types.feature} />
	)),
	tile("kinds", 15, "Custom issue type", src.types, issueTypes, () => (
		<GitHubIssueType type={f.types.incident} />
	)),
	tile(
		"kinds",
		16,
		"Sub-issues",
		src.sub,
		sub,
		(r) => <GitHubSubIssues items={f.subIssues} register={r} />,
		wide,
	),
	tile(
		"kinds",
		17,
		"Blocked by",
		src.dependencies,
		needed("Issue.blockedBy"),
		(r) => (
			<div className={cn(s.base, s.group)}>
				<BlockedIcon />
				Blocked by <GitHubReference place={{ kind: "number", number: 320 }} register={r} />{" "}
				<bdi>{f.subIssues[2].title}</bdi>
			</div>
		),
		wide,
	),
	tile(
		"kinds",
		18,
		"Discussion",
		src.answer,
		needed("Discussion.category, title, comments, upvotes and answer"),
		(r) => <GitHubDiscussion topic={topic} register={r} />,
		wide,
	),
	tile(
		"kinds",
		19,
		"Pull request review",
		src.review,
		available("WorkItemDTO.reviewers[].user and state"),
		(r) => (
			<div className={cn(s.base, s.group)}>
				<GitHubIdentity actor={f.reviewer} register={r} />
				<State state={reviewers.CHANGES_REQUESTED} register={r} />
			</div>
		),
	),
	tile(
		"kinds",
		20,
		"Review thread",
		src.comment,
		threads,
		(r) => <GitHubReviewThread thread={f.thread} register={r} />,
		wide,
	),
	tile(
		"kinds",
		21,
		"Comment",
		src.comment,
		needed("IssueComment.body, author, timestamps and reactions"),
		(r) => <GitHubComment comment={f.comment} register={r} />,
		wide,
	),
	tile(
		"kinds",
		22,
		"Commit",
		src.git,
		needed("Commit.oid, authors, messageHeadline, committedDate and signature"),
		(r) => <GitHubCommit commit={commit} register={r} />,
		wide,
	),
	tile("kinds", 23, "Branch", src.git, needed("Ref.name, default branch and branch rules"), (r) => (
		<GitHubBranchRow name="main" states={["DEFAULT", "PROTECTED"]} register={r} />
	)),
	tile(
		"kinds",
		24,
		"Status checks",
		src.checks,
		available("WorkItemDTO.checks"),
		(r) => <GitHubMergeBox data={{ checks: { state: "PENDING" } }} register={r} />,
		wide,
	),
	tile(
		"kinds",
		25,
		"Check run",
		src.run,
		checkRuns,
		(r) => <GitHubCheckRun run={f.failing[1]} register={r} />,
		wide,
	),
	tile(
		"kinds",
		26,
		"Workflow run",
		src.actions,
		needed("WorkflowRun, its jobs and their dependencies"),
		(r) => <GitHubWorkflow run={f.workflow} register={r} />,
		wide,
	),
	tile(
		"kinds",
		27,
		"Deployment",
		src.deploy,
		needed("Deployment.environment, creator, state, ref, commit and time"),
		(r) => <GitHubDeployment deployment={deploy} register={r} />,
		wide,
	),
	tile(
		"kinds",
		28,
		"Release",
		src.release,
		needed("Release, tag, notes and assets"),
		(r) => <GitHubRelease release={release} register={r} />,
		wide,
	),
	tile("kinds", 29, "Labels", src.label, labels, () => <GitHubLabels labels={f.labels} />, {
		...wide,
		note: "The repository supplies its labels. WorkItemDTO does not identify which labels apply to the issue.",
	}),
	tile(
		"kinds",
		30,
		"Milestone",
		src.issue,
		needed("Milestone.title, state, dueOn and issue counts"),
		(r) => <GitHubMilestone milestone={milestone} register={r} />,
		wide,
	),
	tile(
		"kinds",
		31,
		"Project item",
		src.projects,
		needed("ProjectV2Item.content and its assignees"),
		(r) => <GitHubProjectCard item={f.issue} register={r} />,
	),
	tile("kinds", 32, "Draft issue", src.projects, needed("DraftIssue.title"), (r) => (
		<GitHubProjectCard
			item={{ kind: "draft", title: "Confirm the new gate number" }}
			register={r}
		/>
	)),
	tile(
		"kinds",
		33,
		"Repository",
		src.repo,
		available("RepositoryInfoDTO.nameWithOwner and description"),
		(r) => (
			<GitHubRepository
				repository={{ name: f.repository, description: "Departure boards for the island ferries." }}
				register={r}
			/>
		),
	),
	tile("kinds", 34, "File", src.git, available("ItemRefDTO.kind = scm.file and path"), (r) => (
		<GitHubFiles files={[{ kind: "file", name: "src/service-day.ts", depth: 0 }]} register={r} />
	)),
	tile(
		"kinds",
		35,
		"Reactions",
		src.reactions,
		needed("ReactionGroup.users.totalCount and viewerHasReacted"),
		() => (
			<GitHubReactions
				items={[
					{ content: "+1", count: 5, viewerHasReacted: true },
					{ content: "-1", count: 1 },
					{ content: "laugh", count: 2 },
					{ content: "hooray", count: 3 },
					{ content: "confused", count: 1 },
					{ content: "heart", count: 4 },
					{ content: "rocket", count: 3 },
					{ content: "eyes", count: 2 },
				]}
			/>
		),
		wide,
	),
	tile("kinds", 36, "Task list", src.writing, needed("Issue.body with task list items"), () => (
		<GitHubChecklist
			items={[
				{ done: true, task: "Check the 00:20 ferry" },
				{ done: true, task: "Check the first trip at 03:00" },
				{ done: false, task: "Confirm the sign at North Pier" },
			]}
		/>
	)),
	tile(
		"kinds",
		37,
		"Merge queue",
		src.queue,
		needed("MergeQueue.entries, position, state and merge group checks"),
		(r) => <GitHubQueue skipped={0} base={f.pull.base} entries={queue} register={r} />,
		wide,
	),
	tile(
		"kinds",
		38,
		"Check suite",
		src.run,
		needed("CheckSuite.app, status and checkRuns"),
		(r) => (
			<div className={cn(s.base, s.box)}>
				<div className={cn(s.head, s.group)}>
					<WorkflowIcon />
					CI <State state={checks.FAILURE} register={r} />
				</div>
				{f.failing.slice(0, 2).map((run) => (
					<GitHubCheckRun key={run.name} run={run} register={r} />
				))}
			</div>
		),
		wide,
	),
	tile(
		"kinds",
		39,
		"Job",
		src.logs,
		needed("WorkflowJob.name, steps and step conclusions"),
		(r) => (
			<div className={cn(s.base, s.box)}>
				<div className={s.head}>timetable</div>
				{(
					[
						{ name: "Set up job", state: "SUCCESS", duration: "2s" },
						{ name: "Run service day tests", state: "FAILURE", duration: "40s" },
					] as const
				).map((step) => (
					<GitHubCheckRun key={step.name} run={step} register={r} />
				))}
			</div>
		),
		wide,
	),
] satisfies Piece[];

const eventFields = {
	draft: ["Draft pull request opened", "PullRequest.isDraft at creation", src.stage],
	ready: ["Ready for review", "ReadyForReviewEvent.actor", src.stage],
	converted: ["Converted to draft", "ConvertToDraftEvent.actor", src.stage],
	closed: ["Pull request closed", "ClosedEvent.actor", src.pull],
	review: ["Review requested", "ReviewRequestedEvent.requestedReviewer", src.review],
	again: ["Review requested again", "ReviewRequestedEvent and prior reviews", src.review],
	remove: ["Review request removed", "ReviewRequestRemovedEvent.requestedReviewer", src.review],
	approved: ["Approved", "PullRequestReview.author, body and submittedAt", src.review],
	changes: ["Changes requested", "PullRequestReview.author, body and submittedAt", src.review],
	commented: ["Comment added", "IssueComment.author, body and createdAt", src.comment],
	reviewed: ["Reviewed", "PullRequestReview.author and submittedAt", src.review],
	dismissed: ["Review dismissed", "ReviewDismissedEvent.actor and review", src.review],
	commits: ["Commits added", "PullRequestCommit.commit and author", src.pull],
	forced: ["Force-pushed", "HeadRefForcePushedEvent.beforeCommit and afterCommit", src.pull],
	enabled: ["Auto-merge enabled", "AutoMergeEnabledEvent.actor", src.auto],
	disabled: ["Auto-merge disabled", "AutoMergeDisabledEvent.actor", src.auto],
	queued: ["Added to the merge queue", "AddedToMergeQueueEvent.actor", src.queue],
	dequeued: ["Removed from the merge queue", "RemovedFromMergeQueueEvent.actor", src.queue],
	merged: ["Merged", "MergedEvent.actor, commit and mergeRefName", src.pull],
	deleted: ["Head branch deleted", "HeadRefDeletedEvent.actor and headRefName", src.branch],
	restored: ["Head branch restored", "HeadRefRestoredEvent.actor and restored ref", src.branch],
	deployed: ["Deployed", "Deployment.creator and environment", src.deploy],
	opened: ["Issue opened", "Issue author and time", src.issue],
	complete: ["Closed as completed", "ClosedEvent.actor and stateReason", src.close],
	declined: ["Closed as not planned", "ClosedEvent.actor and stateReason", src.close],
	duplicate: [
		"Closed as a duplicate",
		"MarkedAsDuplicateEvent.canonical and closing reason",
		src.statuses,
	],
	reopened: ["Reopened", "ReopenedEvent.actor", src.events],
	locked: ["Conversation locked", "LockedEvent.actor", src.events],
	unlocked: ["Conversation unlocked", "UnlockedEvent.actor", src.events],
	linked: ["Cross-reference", "CrossReferencedEvent.source", src.events],
	subissue: ["Sub-issue added", "SubIssueAddedEvent.subIssue", src.sub],
	assigned: ["Assignee added", "AssignedEvent.assignee", src.events],
	labeled: ["Label added", "LabeledEvent.label", src.events],
	unlabeled: ["Label removed", "UnlabeledEvent.label", src.events],
	milestone: ["Milestone added", "MilestonedEvent.milestoneTitle", src.events],
	project: ["Added to project", "AddedToProjectV2Event.project", src.projects],
	renamed: ["Title changed", "RenamedTitleEvent.previousTitle and currentTitle", src.events],
} satisfies Record<keyof typeof actions, [string, string, string]>;

function activity(event: GitHubEventData & { id: number }): Piece {
	const [label, field, source] = eventFields[event.action];
	return tile(
		"activities",
		event.id,
		label,
		source,
		event.action === "opened" ? available("WorkItemDTO.author and createdAt") : needed(field),
		(r) => <GitHubEvent event={event} register={r} />,
		{ ...wide, compare: event.action === "commented" ? "comment" : undefined },
	);
}
const activities = [...f.events, ...f.issueEvents, ...f.otherEvents].map(activity);
function identity(
	n: number,
	label: string,
	actor: GitHubActor,
	availability: Availability,
	source = src.actors,
) {
	return tile("people", n, label, source, availability, (r) => (
		<GitHubIdentity actor={actor} register={r} />
	));
}
const people = [
	identity(
		190,
		"Author",
		{ ...f.author, role: "Author" },
		available("WorkItemDTO.author.login and avatarUrl"),
	),
	identity(191, "Member", { ...f.reviewer, role: "Member" }, roles),
	identity(192, "Owner", { ...f.maintainer, role: "Owner" }, roles),
	identity(193, "First-time contributor", { ...f.author, role: "First-time contributor" }, roles),
	identity(194, "Contributor", { ...f.reviewer, role: "Contributor" }, roles),
	identity(195, "Collaborator", { ...f.maintainer, role: "Collaborator" }, roles),
	identity(
		196,
		"Code owner",
		{ ...f.reviewer, role: "Code owner" },
		needed("CODEOWNERS match for the changed path"),
		src.owners,
	),
	identity(197, "Team", f.team, needed("Team organization, slug and avatar"), src.teams),
	identity(
		198,
		"Bot",
		f.bot,
		available("ActivityPersonDTO.kind = BOT, person.login and person.avatarUrl"),
	),
	identity(199, "GitHub App", f.app, needed("GitHub App name and avatar")),
	identity(
		200,
		"Organization",
		{ kind: "organization", login: "harbor-notes", avatar: f.team.avatar },
		needed("Organization login and avatar"),
	),
	tile(
		"people",
		201,
		"Participants",
		src.avatar,
		needed("The actual participants on this issue or pull request"),
		(r) => <GitHubAvatars actors={[f.author, f.reviewer, f.maintainer]} register={r} />,
	),
	tile(
		"people",
		202,
		"Reviewers",
		src.review,
		available("WorkItemDTO.reviewers[].user and state on open work"),
		(r) => <GitHubReviewers people={f.reviewers.slice(0, 2)} register={r} />,
		{ ...wide, compare: "people" },
	),
	tile(
		"people",
		203,
		"Team review request",
		src.review,
		available("WorkItemDTO.requestedTeams[].name"),
		(r) => (
			<GitHubReviewers
				people={[{ actor: { kind: "team", login: "Schedules" }, state: "REQUESTED" }]}
				register={r}
			/>
		),
		wide,
	),
	tile(
		"people",
		204,
		"Co-authored-by",
		src.git,
		needed("Commit.authors and roles"),
		(r) => (
			<div className={cn(s.base, s.group)}>
				<GitHubIdentity actor={f.author} register={r} /> and{" "}
				<GitHubIdentity actor={f.reviewer} register={r} /> committed
			</div>
		),
		wide,
	),
] satisfies Piece[];

function reference(
	n: number,
	label: string,
	place: GitHubPlace,
	support: Availability,
	source = src.refs,
	note?: string,
) {
	return tile(
		"references",
		n,
		label,
		source,
		support,
		(r) => <GitHubReference place={place} register={r} />,
		{ note },
	);
}
const references = [
	reference(
		210,
		"Issue number",
		{ kind: "number", number: 317 },
		available("ItemRefDTO.label on a GitHub issue"),
	),
	reference(
		211,
		"Pull request number",
		{ kind: "number", number: 324 },
		available("ItemRefDTO.label on a GitHub pull request"),
	),
	reference(
		212,
		"Cross-repository reference",
		{ kind: "number", number: 324, repository: f.repository },
		available("WorkItemDTO.repository.nameWithOwner and number"),
	),
	reference(
		213,
		"Commit SHA",
		{ kind: "commit", sha: "8e9176a" },
		available("EvidenceCitationDTO.commit"),
	),
	reference(
		214,
		"Cross-repository commit",
		{ kind: "commit", repository: f.repository, sha: "8e9176a" },
		needed("Verified repository and commit reference"),
	),
	reference(
		215,
		"Repository",
		{ kind: "repository", name: f.repository },
		available("RepositoryInfoDTO.nameWithOwner"),
		src.repo,
	),
	reference(
		216,
		"GitHub Enterprise Server",
		{ kind: "repository", name: f.repository, host: "git.harbor.example" },
		needed("Verified source host on the repository"),
		src.repo,
	),
	reference(
		217,
		"Branch",
		{ kind: "branch", name: f.pull.head },
		needed("PullRequest.headRefName"),
		src.git,
	),
	reference(218, "Tag", { kind: "tag", name: "v2.8.0" }, needed("Release.tagName"), src.release),
	reference(219, "Mention", { kind: "mention", login: f.author.login }, actors, src.writing),
	reference(
		220,
		"Team mention",
		{ kind: "mention", login: f.team.login },
		needed("Team slug and organization"),
		src.teams,
	),
	reference(
		221,
		"Line range",
		{ kind: "lines", path: "src/service-day.ts", start: 40, end: 42, commit: "a53d2b1" },
		available("EvidenceCitationDTO.path, startLine, endLine and commit"),
	),
	reference(
		222,
		"Ambiguous reference",
		{ kind: "ambiguous", number: 324, repositories: [f.repository, "harbor-notes/board"] },
		example,
		src.refs,
		"The number alone does not identify a repository.",
	),
	reference(
		223,
		"Unavailable reference",
		{ kind: "unavailable" },
		needed("An explicit refusal without target metadata"),
		src.refs,
	),
	reference(
		224,
		"Deleted",
		{ kind: "deleted" },
		needed("Confirmed deletion distinct from lost access"),
		src.refs,
	),
	tile(
		"references",
		225,
		"Issue closed by a pull request",
		src.close,
		needed("PullRequest.closingIssuesReferences"),
		(r) => (
			<div className={cn(s.base, s.group)}>
				<GitHubReference register={r} place={{ kind: "number", number: 324 }} />
				<ArrowRightIcon />
				Fixes <GitHubReference register={r} place={{ kind: "number", number: 317 }} />
			</div>
		),
	),
	tile(
		"references",
		226,
		"Compare branches",
		src.git,
		needed("Base and head refs, aheadBy and behindBy"),
		(r) => (
			<GitHubBranchRow
				register={r}
				states={[]}
				name={f.pull.head}
				comparison={{ behind: 2, ahead: 3 }}
			/>
		),
	),
	tile(
		"references",
		227,
		"Permalink",
		src.refs,
		example,
		(r) => (
			<GitHubReference
				register={r}
				href="https://git.harbor.example/harbor-notes/timetable/blob/a53d2b1/src/service-day.ts#L42"
				place={{ kind: "lines", path: "src/service-day.ts", start: 42, commit: "a53d2b1" }}
			/>
		),
		{ note: "The link uses an invented GitHub Enterprise Server host." },
	),
] satisfies Piece[];

const evidence = [
	tile(
		"evidence",
		230,
		"Files changed",
		src.diff,
		changes,
		(r) => <GitHubDiff diff={f.diff} register={r} />,
		wide,
	),
	tile(
		"evidence",
		231,
		"Comment on a line",
		src.comment,
		threads,
		(r) => <GitHubDiff diff={{ ...f.diff, viewed: false, thread: f.thread }} register={r} />,
		wide,
	),
	tile(
		"evidence",
		232,
		"Suggested change",
		src.comment,
		needed("Review comment suggestion and original code"),
		(r) => <GitHubReviewThread thread={f.thread} register={r} />,
		wide,
	),
	tile(
		"evidence",
		233,
		"Outdated conversation",
		src.comment,
		threads,
		(r) => <GitHubReviewThread thread={{ ...f.thread, outdated: true }} register={r} />,
		wide,
	),
	tile(
		"evidence",
		234,
		"Resolved conversation",
		src.comment,
		threads,
		(r) => <GitHubReviewThread thread={f.resolved} register={r} />,
		wide,
	),
	tile(
		"evidence",
		235,
		"Word diff",
		src.diff,
		needed("Before and after lines on the same hunk"),
		(r) => (
			<GitHubDiff
				register={r}
				diff={{
					location: "guide.md",
					text: "-The service day starts at midnight.\n+The service day starts at 03:00.",
				}}
			/>
		),
		wide,
	),
	tile(
		"evidence",
		236,
		"Changed files",
		src.diff,
		needed("PullRequest.files and viewerViewedState"),
		(r) => (
			<GitHubFiles
				register={r}
				files={[
					{ kind: "directory", depth: 0, name: "src" },
					{ kind: "file", depth: 1, name: "service-day.ts", change: "Modified", viewed: true },
					{ kind: "directory", depth: 0, name: "test" },
					{ kind: "file", depth: 1, name: "overnight.ts", change: "Added" },
					{ kind: "file", depth: 1, name: "stops.ts → piers.ts", change: "Renamed" },
					{ kind: "file", depth: 0, name: "test-data.csv", change: "Removed" },
				]}
			/>
		),
	),
	tile("evidence", 237, "Diffstat", src.diff, changes, () => (
		<div className={cn(s.base, s.stack)}>
			<GitHubDiffStat changes={f.pull.changes} />
			<GitHubDiffStat changes={{ additions: 0, deletions: 1902 }} />
			<GitHubDiffStat changes={{ additions: 2, deletions: 1 }} />
		</div>
	)),
	tile(
		"evidence",
		238,
		"Job log",
		src.logs,
		needed("Workflow job log, line offsets and error annotations"),
		(r) => <GitHubLog log={f.log} register={r} />,
		wide,
	),
	tile(
		"evidence",
		239,
		"Failed job",
		src.logs,
		needed("Job conclusion and its log excerpt"),
		(r) => (
			<div className={cn(s.base, s.stack)}>
				<GitHubCheckRun run={f.failing[1]} register={r} />
				<GitHubLog log={f.log} register={r} />
			</div>
		),
		wide,
	),
	tile(
		"evidence",
		240,
		"Commit history",
		src.git,
		needed("PullRequest.commits, messages and signatures"),
		(r) => (
			<div className={cn(s.base, s.box)}>
				{[
					commit,
					{
						...commit,
						authors: [f.author],
						sha: "a53d2b1",
						subject: "Keep the night service until 03:00",
						when: "yesterday",
					},
					{
						...commit,
						authors: [f.author],
						sha: "eb6e2fc",
						subject: "Add the midnight sailing to the fixture",
						when: "yesterday",
					},
				].map((c) => (
					<div key={c.sha} className={s.pad}>
						<GitHubCommit register={r} commit={c} />
					</div>
				))}
			</div>
		),
		wide,
	),
	tile(
		"evidence",
		241,
		"Comment preview",
		src.comment,
		example,
		(r) => (
			<GitHubComment
				register={r}
				comment={{
					author: { kind: "bot", login: "Hephaestus" },
					when: "just now",
					body: "At 03:00 the new service day starts. The comparison still sends that trip to yesterday.\n\nCheck the exact boundary as well as a trip on either side.",
				}}
			/>
		),
		{ ...wide, note: "An example of a comment before delivery." },
	),
	tile(
		"evidence",
		242,
		"Diff excerpt",
		src.diff,
		needed("A verified hunk with before and after lines"),
		(r) => (
			<NativeEvidence
				register={r}
				to={f.previewData.to}
				facts={{ evidence: { kind: "diff", text: f.diff.text, location: f.diff.location } }}
			/>
		),
		wide,
	),
	tile(
		"evidence",
		243,
		"Comment excerpt",
		src.comment,
		needed("A verified comment excerpt and its exact file location"),
		(r) => (
			<NativeEvidence
				register={r}
				to={f.previewData.to}
				facts={{
					evidence: { kind: "comment", text: f.response.body, location: "src/service-day.ts" },
				}}
			/>
		),
		wide,
	),
	tile(
		"evidence",
		244,
		"Log excerpt",
		src.logs,
		needed("Log text and location"),
		(r) => (
			<NativeEvidence
				register={r}
				to={f.previewData.to}
				facts={{ evidence: { kind: "log", text: f.log.text, location: f.log.location } }}
			/>
		),
		wide,
	),
	tile(
		"evidence",
		245,
		"No description provided.",
		src.pull,
		needed("Confirmed empty pull request body"),
		(r) => (
			<GitHubComment register={r} comment={{ author: f.author, when: "yesterday", body: "" }} />
		),
		wide,
	),

	tile(
		"evidence",
		246,
		"Branch history",
		src.history,
		needed("The common ancestor, intervening commits and two parents of the merge commit"),
		(r) => (
			<GitHubBranchHistory
				register={r}
				history={{
					base: f.pull.base,
					head: f.pull.head,
					parent: "9225f9a",
					commits: [
						f.events[2].commits[0].sha,
						f.events[2].commits[1].sha,
						f.events[6].commits[0].sha,
					],
					merge: f.events[11].sha,
				}}
			/>
		),
		wide,
	),
	tile(
		"evidence",
		247,
		"Check annotation",
		src.annotation,
		needed("CheckRun annotations with level, message, path and line"),
		(r) => (
			<GitHubDiff
				register={r}
				diff={{
					...f.diff,
					annotation: {
						level: "FAILURE",
						check: f.failing[1].name,
						line: 42,
						message: "The 03:00 sailing belongs to Tuesday. Received Monday instead.",
					},
				}}
			/>
		),
		wide,
	),

	tile(
		"evidence",
		248,
		"Selected lines",
		src.diff,
		needed("The verified hunk for EvidenceCitationDTO.side, startLine and endLine"),
		(r) => (
			<GitHubDiff
				register={r}
				diff={{ ...f.diff, selection: { side: "NEW", startLine: 41, endLine: 42 } }}
			/>
		),
		wide,
	),
] satisfies Piece[];

export function PullConversation({ register }: { register: Register }) {
	return (
		<GitHubConversation
			work={f.earlierPull}
			description={{
				author: { ...f.author, role: "Author" },
				when: f.pull.when,
				body: f.pull.body,
			}}
			reviews={f.reviewers.filter((person) => person.state !== "APPROVED")}
			events={f.events.slice(3, 6)}
			merge={f.blocked}
			register={register}
		/>
	);
}

export function DayOfWork({ register }: { register: Register }) {
	return (
		<div className={cn(s.base, s.stack)}>
			<GitHubPullHeader register={register} work={f.merged} />
			<GitHubComment
				register={register}
				comment={{ author: { ...f.author, role: "Author" }, when: f.pull.when, body: f.pull.body }}
			/>
			<GitHubTimeline register={register} events={f.events.slice(0, 5)} />
			<GitHubWorkflow register={register} run={f.workflow} />
			<GitHubLog register={register} log={f.log} />
			<GitHubEvent register={register} event={f.events[5]} />
			<GitHubDiff register={register} diff={{ ...f.diff, thread: f.resolved }} />
			<GitHubEvent register={register} event={f.events[6]} />
			<GitHubDiff register={register} diff={f.corrected} />
			<GitHubWorkflow register={register} run={f.rerun} />
			<GitHubTimeline register={register} events={f.events.slice(7, 10)} />
			<GitHubMergeBox register={register} data={f.approved} />
			<GitHubTimeline register={register} events={f.events.slice(10)} />
			<GitHubDeployment register={register} deployment={deploy} />
		</div>
	);
}
const compositions = [
	tile(
		"compositions",
		250,
		"Pull request row",
		src.pull,
		richer,
		(r) => (
			<div className={cn(s.base, s.box)}>
				<GitHubWorkRow work={f.pull} register={r} />
			</div>
		),
		wide,
	),
	tile(
		"compositions",
		251,
		"Issue card",
		src.issue,
		sub,
		(r) => <GitHubIssueCard register={r} issue={f.issue} subIssues={f.subIssues} />,
		wide,
	),
	tile(
		"compositions",
		252,
		"Pull request hovercard",
		src.pull,
		richer,
		(r) => <GitHubHovercard work={f.pull} register={r} />,
		wide,
	),
	tile(
		"compositions",
		253,
		"Issue hovercard",
		src.issue,
		needed("Issue.body, labels, type and participants"),
		(r) => <GitHubHovercard work={f.issue} register={r} />,
		wide,
	),
	tile(
		"compositions",
		254,
		"Conversation",
		src.pull,
		richer,
		(r) => <PullConversation register={r} />,
		wide,
	),
	tile(
		"compositions",
		255,
		"Review required",
		src.review,
		available("WorkItemDTO.reviewDecision, checks and reviewers"),
		(r) => (
			<div className={cn(s.base, s.stack)}>
				<GitHubReviewers
					register={r}
					people={[
						{ actor: f.reviewer, state: "REQUESTED" },
						{ actor: f.maintainer, state: "APPROVED" },
					]}
				/>
				<GitHubMergeBox
					register={r}
					data={{ decision: "REVIEW_REQUIRED", checks: { state: "SUCCESS" } }}
				/>
			</div>
		),
		{ ...wide, note: "One reviewer approved. The pull request still needs a review." },
	),
	tile(
		"compositions",
		256,
		"Merge conflicts",
		src.pull,
		needed("PullRequest.mergeStateStatus and conflicting files"),
		(r) => (
			<GitHubMergeBox
				register={r}
				data={{
					decision: "APPROVED",
					checks: { state: "SUCCESS" },
					mergeState: "DIRTY",
					details: "src/service-day.ts",
				}}
			/>
		),
		wide,
	),
	tile(
		"compositions",
		257,
		"Auto-merge",
		src.auto,
		needed("PullRequest.autoMergeRequest and check runs"),
		(r) => (
			<GitHubMergeBox
				register={r}
				data={{
					decision: "APPROVED",
					checks: {
						state: "PENDING",
						runs: [f.passed[0], { name: "CI / timetable", state: "IN_PROGRESS", required: true }],
					},
					autoMerge: { actor: f.maintainer.login, method: "squash" },
				}}
			/>
		),
		wide,
	),
	tile(
		"compositions",
		258,
		"Merge queue checks",
		src.queue,
		needed("Merge group commit, check runs and entry state"),
		(r) => (
			<GitHubQueue
				skipped={0}
				register={r}
				base="main"
				entries={[{ ...queue[1], position: 1, state: "UNMERGEABLE", runs: [f.failing[1]] }]}
			/>
		),
		wide,
	),
	tile(
		"compositions",
		259,
		"Timeline",
		src.timeline,
		example,
		(r) => <GitHubTimeline register={r} events={f.events} />,
		{ ...wide, note: "From draft to deployment on the same pull request." },
	),
	tile(
		"compositions",
		260,
		"Issue timeline",
		src.events,
		example,
		(r) => <GitHubTimeline register={r} events={f.issueEvents} />,
		wide,
	),
	tile(
		"compositions",
		261,
		"Issues and pull requests",
		src.issue,
		example,
		(r) => (
			<div className={cn(s.base, s.box)}>
				{[f.draft, f.pull, f.issue, f.subIssues[0], f.subIssues[1], f.docFix].map((item) => (
					<GitHubWorkRow key={item.number} work={item} register={r} />
				))}
			</div>
		),
		wide,
	),
	tile(
		"compositions",
		262,
		"Board",
		src.projects,
		needed("ProjectV2 status options, cards and assignees"),
		(r) => <GitHubProject name="Night service" columns={f.project} register={r} />,
		wide,
	),
	tile(
		"compositions",
		263,
		"Inbox",
		src.inbox,
		needed("Inbox threads, notification reasons and read state"),
		(r) => <GitHubInbox register={r} items={f.inbox} />,
		wide,
	),
	tile("compositions", 264, "All caught up", src.inbox, example, (r) => (
		<GitHubInbox register={r} items={[]} />
	)),
	tile(
		"compositions",
		265,
		"Repository details",
		src.repo,
		needed("Repository visibility, language, watch, fork and star counts"),
		(r) => (
			<GitHubRepository
				register={r}
				repository={{
					name: f.repository,
					visibility: "Public",
					description: "Ferry arrivals and departures for the harbor displays.",
					language: "TypeScript",
					stars: 1218,
					forks: 38,
					watchers: 14,
					starred: true,
				}}
			/>
		),
		wide,
	),
	tile(
		"compositions",
		266,
		"Pull request on a phone",
		src.pull,
		example,
		(r) => (
			<div className={w.phone}>
				<PullConversation register={r} />
			</div>
		),
		wide,
	),
	tile(
		"compositions",
		267,
		"Long title and labels",
		src.label,
		example,
		(r) => (
			<div className={cn(s.base, s.box)}>
				<GitHubWorkRow
					work={{
						...f.issue,
						title:
							"Show the overnight sailing at the correct pier when HarborNorthInterchangeDepartureBoardConfiguration changes just before midnight",
						labels: f.labels,
					}}
					register={r}
				/>
			</div>
		),
		wide,
	),
	tile(
		"compositions",
		268,
		"Right-to-left title",
		src.writing,
		example,
		(r) => (
			<div dir="rtl" className={cn(s.base, s.box)}>
				<GitHubWorkRow
					register={r}
					work={{ ...f.issue, title: "لا تظهر رحلة العبّارة بعد منتصف الليل" }}
				/>
			</div>
		),
		wide,
	),
	tile(
		"compositions",
		269,
		"Pull request preview",
		src.pull,
		needed("Verified source and applied labels on the pull request"),
		(r) => <NativePreview register={r} {...f.previewData} />,
		wide,
	),
	tile(
		"compositions",
		270,
		"Unknown state",
		src.pull,
		example,
		(r) => (
			<NativePreview
				register={r}
				to={{ ...f.previewData.to, state: { code: "NEW_STATE", name: "State unknown" } }}
			/>
		),
		wide,
	),
	tile(
		"compositions",
		271,
		"A day on the pull request",
		src.pull,
		example,
		(r) => <DayOfWork register={r} />,
		{
			...wide,
			note: "The first run fails at 03:00. A line review leads to a fix, two approvals, a merge and a deployment.",
		},
	),
] satisfies Piece[];

export const board = {
	adapter,
	prefix: "GH",
	summary:
		"Follow the missing 00:20 ferry from an issue through review, a failed check, the merge queue and deployment.",
	pieces: [
		...brand,
		...kinds,
		...lifecycle,
		...activities,
		...people,
		...references,
		...evidence,
		...compositions,
		...additional,
	],
	flows,
} satisfies Board;
