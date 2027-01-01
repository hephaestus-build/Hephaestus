import {
	AlertIcon,
	AppsIcon,
	ArchiveIcon,
	ArrowRightIcon,
	BellIcon,
	BlockedIcon,
	CalendarIcon,
	CheckCircleFillIcon,
	CheckCircleIcon,
	CheckIcon,
	CheckboxFillIcon,
	ChecklistIcon,
	ChevronDownIcon,
	ChevronRightIcon,
	ChevronUpIcon,
	CircleIcon,
	CircleSlashIcon,
	ClockIcon,
	CodeReviewIcon,
	CommentDiscussionIcon,
	CommentIcon,
	CrossReferenceIcon,
	DashIcon,
	DiffAddedIcon,
	DiffModifiedIcon,
	DiffRemovedIcon,
	DiffRenamedIcon,
	DiscussionClosedIcon,
	DiscussionDuplicateIcon,
	DiscussionOutdatedIcon,
	DotFillIcon,
	DownloadIcon,
	DuplicateIcon,
	EyeIcon,
	FileCodeIcon,
	FileDiffIcon,
	FileDirectoryFillIcon,
	GitBranchIcon,
	GitCommitIcon,
	GitMergeIcon,
	GitMergeQueueIcon,
	GitPullRequestClosedIcon,
	GitPullRequestDraftIcon,
	GitPullRequestIcon,
	HourglassIcon,
	HubotIcon,
	InboxIcon,
	InfoIcon,
	IssueClosedIcon,
	IssueDraftIcon,
	IssueOpenedIcon,
	IssueReopenedIcon,
	IssueTracksIcon,
	LightBulbIcon,
	LockIcon,
	LockupGithubIcon,
	LogoGithubIcon,
	MarkGithubIcon,
	MilestoneIcon,
	NoEntryIcon,
	NoteIcon,
	OrganizationIcon,
	PauseIcon,
	PencilIcon,
	PeopleIcon,
	PersonIcon,
	PlayIcon,
	ProjectIcon,
	QuestionIcon,
	ReleaseIcon,
	RepoForkedIcon,
	RepoIcon,
	RepoLockedIcon,
	RepoPushIcon,
	ReportIcon,
	RocketIcon,
	SearchIcon,
	ServerIcon,
	ShieldCheckIcon,
	ShieldLockIcon,
	SkipIcon,
	SquareIcon,
	StarFillIcon,
	StarIcon,
	StopIcon,
	StopwatchIcon,
	SyncIcon,
	TagIcon,
	TerminalIcon,
	TrashIcon,
	TriangleUpIcon,
	UnlockIcon,
	UnverifiedIcon,
	VerifiedIcon,
	WorkflowIcon,
	XCircleFillIcon,
	XIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { useState } from "react";
import { adapter } from "@/integrations/github/artwork";
import { planning, project } from "@/integrations/github/components/library-states";
import { Link } from "@/integrations/github/components/Link";
import { Search } from "@/integrations/github/components/Search";
import {
	pulls,
	issues,
	issueReasons,
	discussion,
	conversation,
	checks,
	reviewers,
	reviews,
	decisions,
	rollup,
	suiteChecks,
	merge,
	queue,
	deployments,
	releases,
	signature,
	milestones,
	branch,
	unseen,
	type GitHubSignal,
} from "@/integrations/github/components/states";
import { actions } from "@/integrations/github/items/pull-request/Timeline";
import { metrics } from "./metrics";
import { sources } from "./sources";
import g from "./Guide.module.css";
import s from "./Primer.module.css";

const meanings = [
	[AlertIcon, "AlertIcon", "Alert or caution"],
	[AppsIcon, "AppsIcon", "Installed GitHub App"],
	[ArchiveIcon, "ArchiveIcon", "Archived repository"],
	[ArrowRightIcon, "ArrowRightIcon", "Direction of a change"],
	[BellIcon, "BellIcon", "Notifications"],
	[BlockedIcon, "BlockedIcon", "Blocked by an issue"],
	[CalendarIcon, "CalendarIcon", "Milestone date"],
	[CheckCircleFillIcon, "CheckCircleFillIcon", "Successful check"],
	[CheckCircleIcon, "CheckCircleIcon", "Completed task"],
	[CheckIcon, "CheckIcon", "Approval or success"],
	[CheckboxFillIcon, "CheckboxFillIcon", "Checked item"],
	[ChecklistIcon, "ChecklistIcon", "Status checks"],
	[ChevronDownIcon, "ChevronDownIcon", "Expand a section"],
	[ChevronRightIcon, "ChevronRightIcon", "Reveal a file"],
	[ChevronUpIcon, "ChevronUpIcon", "Collapse a section"],
	[CircleIcon, "CircleIcon", "Queued or pending check"],
	[CircleSlashIcon, "CircleSlashIcon", "Skipped check"],
	[ClockIcon, "ClockIcon", "Waiting for review"],
	[CodeReviewIcon, "CodeReviewIcon", "Pull request review"],
	[CommentDiscussionIcon, "CommentDiscussionIcon", "Discussion or thread"],
	[CommentIcon, "CommentIcon", "Comment"],
	[CrossReferenceIcon, "CrossReferenceIcon", "Linked work"],
	[DashIcon, "DashIcon", "Neutral result"],
	[DiffAddedIcon, "DiffAddedIcon", "Added file"],
	[DiffModifiedIcon, "DiffModifiedIcon", "Modified file"],
	[DiffRemovedIcon, "DiffRemovedIcon", "Removed file"],
	[DiffRenamedIcon, "DiffRenamedIcon", "Renamed file"],
	[DiscussionClosedIcon, "DiscussionClosedIcon", "Closed discussion"],
	[DiscussionDuplicateIcon, "DiscussionDuplicateIcon", "Duplicate discussion"],
	[DiscussionOutdatedIcon, "DiscussionOutdatedIcon", "Outdated discussion"],
	[DotFillIcon, "DotFillIcon", "Pending status"],
	[DownloadIcon, "DownloadIcon", "Download in progress"],
	[DuplicateIcon, "DuplicateIcon", "Duplicate issue"],
	[EyeIcon, "EyeIcon", "Reviewer requested"],
	[FileCodeIcon, "FileCodeIcon", "File contents"],
	[FileDiffIcon, "FileDiffIcon", "Changed files"],
	[FileDirectoryFillIcon, "FileDirectoryFillIcon", "Folder"],
	[GitBranchIcon, "GitBranchIcon", "Branch"],
	[GitCommitIcon, "GitCommitIcon", "Commit"],
	[GitMergeIcon, "GitMergeIcon", "Merged pull request"],
	[GitMergeQueueIcon, "GitMergeQueueIcon", "Merge queue"],
	[GitPullRequestClosedIcon, "GitPullRequestClosedIcon", "Closed pull request"],
	[GitPullRequestDraftIcon, "GitPullRequestDraftIcon", "Draft pull request"],
	[GitPullRequestIcon, "GitPullRequestIcon", "Pull request"],
	[HourglassIcon, "HourglassIcon", "Waiting for a check"],
	[HubotIcon, "HubotIcon", "Automation account"],
	[InboxIcon, "InboxIcon", "Inbox"],
	[InfoIcon, "InfoIcon", "Information"],
	[IssueClosedIcon, "IssueClosedIcon", "Closed issue"],
	[IssueDraftIcon, "IssueDraftIcon", "Draft issue"],
	[IssueOpenedIcon, "IssueOpenedIcon", "Issue"],
	[IssueReopenedIcon, "IssueReopenedIcon", "Reopened issue"],
	[IssueTracksIcon, "IssueTracksIcon", "Sub-issues"],
	[LightBulbIcon, "LightBulbIcon", "Tip"],
	[LockIcon, "LockIcon", "Locked conversation"],
	[LockupGithubIcon, "LockupGithubIcon", "GitHub logo and name"],
	[LogoGithubIcon, "LogoGithubIcon", "GitHub wordmark"],
	[MarkGithubIcon, "MarkGithubIcon", "GitHub mark"],
	[MilestoneIcon, "MilestoneIcon", "Milestone"],
	[NoEntryIcon, "NoEntryIcon", "Blocked run"],
	[NoteIcon, "NoteIcon", "Notes"],
	[OrganizationIcon, "OrganizationIcon", "Organization"],
	[PauseIcon, "PauseIcon", "Paused work"],
	[PencilIcon, "PencilIcon", "Edited text"],
	[PeopleIcon, "PeopleIcon", "Team or participants"],
	[PersonIcon, "PersonIcon", "Person"],
	[PlayIcon, "PlayIcon", "Run started"],
	[ProjectIcon, "ProjectIcon", "Project"],
	[QuestionIcon, "QuestionIcon", "Unknown state"],
	[ReleaseIcon, "ReleaseIcon", "Release"],
	[RepoForkedIcon, "RepoForkedIcon", "Fork"],
	[RepoIcon, "RepoIcon", "Repository"],
	[RepoLockedIcon, "RepoLockedIcon", "Private repository"],
	[RepoPushIcon, "RepoPushIcon", "Pushed changes"],
	[ReportIcon, "ReportIcon", "Error report"],
	[RocketIcon, "RocketIcon", "Deployment"],
	[SearchIcon, "SearchIcon", "Filter results"],
	[ServerIcon, "ServerIcon", "GitHub Enterprise Server"],
	[ShieldCheckIcon, "ShieldCheckIcon", "Branch protection"],
	[ShieldLockIcon, "ShieldLockIcon", "Restricted access"],
	[SkipIcon, "SkipIcon", "Not planned"],
	[SquareIcon, "SquareIcon", "Unchecked item"],
	[StarFillIcon, "StarFillIcon", "Starred repository"],
	[StarIcon, "StarIcon", "Repository stars"],
	[StopIcon, "StopIcon", "Stopped check"],
	[StopwatchIcon, "StopwatchIcon", "Run duration"],
	[SyncIcon, "SyncIcon", "Request another review"],
	[TagIcon, "TagIcon", "Label or tag"],
	[TerminalIcon, "TerminalIcon", "Job log"],
	[TrashIcon, "TrashIcon", "Deleted item"],
	[TriangleUpIcon, "TriangleUpIcon", "Upvotes"],
	[UnlockIcon, "UnlockIcon", "Unlocked conversation"],
	[UnverifiedIcon, "UnverifiedIcon", "Unverified signature"],
	[VerifiedIcon, "VerifiedIcon", "Verified signature"],
	[WorkflowIcon, "WorkflowIcon", "Workflow run"],
	[XCircleFillIcon, "XCircleFillIcon", "Failed check"],
	[XIcon, "XIcon", "Failure or dismissal"],
] as const;

const groups: Record<string, Record<string, GitHubSignal>> = {
	"Pull request": pulls,
	Issue: issues,
	Closure: issueReasons,
	"Issue status": planning,
	Discussion: discussion,
	Conversation: conversation,
	Reviewer: reviewers,
	Review: reviews,
	Decision: decisions,
	Checks: rollup,
	Check: suiteChecks,
	Merge: merge,
	Queue: queue,
	Deployment: deployments,
	Release: releases,
	Signature: signature,
	Project: project,
	Milestone: milestones,
	Branch: branch,
	Event: actions,
	Work: { unseen },
};
const states = Object.entries(groups).flatMap(([group, values]) =>
	Object.values(values).map((state) => ({
		icon: state.icon,
		ink: state.ink,
		text: `${group} · ${state.label}`,
	})),
);
const catalogue = meanings.map(([Icon, name, use]) => {
	const examples = states.filter(({ icon }) => icon === Icon);
	const slug = name
		.replace(/Icon$/u, "")
		.replaceAll(/(?<lower>[a-z])(?<upper>[A-Z])/gu, "$<lower>-$<upper>")
		.toLowerCase();
	return {
		Icon,
		name,
		slug,
		use,
		examples,
		index: [slug, name, use, ...examples.map((item) => item.text)].join(" ").toLowerCase(),
	};
});

const icons = [
	[issues.OPEN, "Issue"],
	[pulls.OPEN, "Pull request"],
	[pulls.DRAFT, "Draft"],
	[pulls.MERGED, "Merged"],
	[reviewers.APPROVED, "Approval"],
	[checks.FAILURE, "Failed check"],
] as const;
export function Icons() {
	const [query, setQuery] = useState("");
	const hits = catalogue.filter((entry) => entry.index.includes(query.toLowerCase().trim()));
	return (
		<div className={cn(s.base, g.guide)}>
			<div className={s.stack}>
				<section className={s.stack}>
					<h2>Work and state icons</h2>
					<p>
						Use the GitHub mark for the provider. Use the Octicon for the kind of work. Keep the
						state icon with its text when the color alone could be ambiguous.
					</p>
					<div className={g.group}>
						{icons.map(([state, name]) => (
							<div key={name} className={s.line}>
								<state.icon size={metrics.icon} aria-hidden className={state.ink} />
								{name}
							</div>
						))}
					</div>
					<div className={s.group}>
						{[
							metrics.small,
							metrics.compact,
							metrics.icon,
							metrics.avatar,
							metrics.inline,
							metrics.large,
						].map((size) => (
							<div key={size} className={s.line}>
								<pulls.OPEN.icon size={size} aria-hidden />
								<code>{size} px</code>
							</div>
						))}
					</div>
				</section>
				<p>
					The first icon shows the shape. The rows below it show how GitHub uses that shape for
					different states.
				</p>
				<Link text="Octicons 19.42.0" href={sources.icons} />
				<Search label="Find an Octicon" value={query} onChange={setQuery} />
				<span role="status" className={s.muted}>
					{hits.length === 0 ? "No matching icons" : `${hits.length} of ${catalogue.length} icons`}
				</span>
			</div>
			<div className={g.cards}>
				{hits.map(({ Icon, name, slug, use, examples }) => (
					<div key={name} className={cn(g.card, g.icon, s.stack)}>
						<div className={s.group}>
							<Icon size={metrics.inline} aria-hidden />
							<h3>{slug}</h3>
						</div>
						<code className={s.muted}>{name}</code>
						<p>{use}</p>
						{examples.map((item) => (
							<div key={item.text} className={cn(g.caption, s.line)}>
								<Icon aria-hidden size={metrics.icon} className={item.ink} />
								{item.text}
							</div>
						))}
					</div>
				))}
			</div>
		</div>
	);
}

const kinds = [
	"github.issue",
	"github.pull_request",
	"github.pull_request_review",
	"scm.comment",
	"scm.branch",
	"scm.file",
	"scm.commit",
	"scm.discussion",
	"github.repository",
	"scm.milestone",
	"scm.label",
	"github.project",
	"scm.workflow_run",
	"scm.check_run",
	"scm.deployment",
	"scm.merge_queue",
	"scm.release",
	"person",
	"team",
	"organization",
	"app",
	"bot",
];
export function KindIcons() {
	return (
		<div className={cn(s.base, g.guide)}>
			<h2>Work without a state</h2>
			<p>Use a neutral icon when the source identifies only the kind of work.</p>
			<div className={g.cards}>
				{kinds.map((kind) => {
					const Icon = adapter.kind(kind);
					return (
						Icon && (
							<div key={kind} className={s.group}>
								<Icon aria-hidden />
								<code>{kind}</code>
							</div>
						)
					);
				})}
			</div>
		</div>
	);
}
