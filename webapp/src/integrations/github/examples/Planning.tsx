import {
	CalendarIcon,
	CheckCircleFillIcon,
	CheckboxFillIcon,
	CommentDiscussionIcon,
	ChevronDownIcon,
	MilestoneIcon,
	ProjectIcon,
	RepoIcon,
	SquareIcon,
	TagIcon,
	TriangleUpIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubComment, type GitHubCommentData } from "@/integrations/github/components/Comment";
import { Counter } from "@/integrations/github/components/Counter";
import {
	GitHubAvatars,
	GitHubIdentity,
	type GitHubActor,
} from "@/integrations/github/components/Identity";
import { Label as Badge } from "@/integrations/github/components/Label";
import { planning, project } from "@/integrations/github/components/library-states";
import { Progress } from "@/integrations/github/components/Progress";
import { RepositoryLabel, type GitHubTag } from "@/integrations/github/components/RepositoryLabel";
import { State } from "@/integrations/github/components/State";
import { discussion, milestones, releases } from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import {
	GitHubHeading,
	GitHubWorkLabels,
	workState,
	type GitHubIssue,
	type GitHubWorkData,
} from "@/integrations/github/items/pull-request/Work";
import { formatNumber } from "@/lib/numbers";
import p from "./Planning.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubMilestoneData {
	name: string;
	open: number;
	closed: number;
	due?: string;
	state: keyof typeof milestones;
}
export function GitHubMilestone({
	milestone,
	register = "native",
}: {
	milestone: GitHubMilestoneData;
	register?: Register;
}) {
	const { name, open, closed, due, state } = milestone;
	const total = open + closed;
	const percent = total === 0 ? undefined : Math.round((closed / total) * 100);
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			<div className={s.group}>
				<MilestoneIcon />
				<bdi className={s.at}>{name}</bdi>
				<Badge text={milestones[state].label} tone="secondary" />
				{due !== undefined && (
					<small className={cn(s.line, s.muted)}>
						<CalendarIcon />
						Due {due}
					</small>
				)}
			</div>
			<Progress total={total} value={closed} label={name} />
			<div className={cn(s.group, s.muted)}>
				{percent !== undefined && (
					<span>
						<b className={s.primary}>{percent}%</b> complete
					</span>
				)}
				<span>
					<b className={s.primary}>{formatNumber(open)}</b> open
				</span>
				<span>
					<b className={s.primary}>{formatNumber(closed)}</b> closed
				</span>
			</div>
		</div>
	);
}

export function GitHubSubIssues({
	items,
	register = "native",
}: {
	items: readonly GitHubIssue[];
	register?: Register;
}) {
	const closed = items.filter((issue) => issue.state !== "OPEN").length;
	return (
		<details open className={cn(s.base, p.children, register === "compact" && s.compact)}>
			<summary className={s.group}>
				<ChevronDownIcon className={s.muted} />
				<b>Sub-issues</b>
				<span className={cn(s.pill, p.total)}>
					<svg
						aria-hidden
						width={metrics.icon}
						height={metrics.icon}
						viewBox="0 0 16 16"
						fill="none"
						strokeWidth="3"
						className={p.ring}
					>
						<circle cx="8" cy="8" r="6" stroke="var(--gh-border)" />
						<circle
							cx="8"
							cy="8"
							r="6"
							stroke="var(--gh-done)"
							pathLength={items.length || 1}
							strokeDasharray={`${closed} ${items.length || 1}`}
						/>
					</svg>
					<span>
						{closed} of {items.length}
					</span>
				</span>
			</summary>
			{items.map((issue) => {
				const status = workState(issue);
				return (
					<div key={`${issue.repository}#${issue.number}`} className={p.item}>
						<status.icon size={metrics.icon} className={status.ink} aria-label={status.label} />
						<span>
							<bdi>{issue.title}</bdi> <span className={s.muted}>#{issue.number}</span>
						</span>
					</div>
				);
			})}
		</details>
	);
}

export function GitHubChecklist({ items }: { items: readonly { task: string; done: boolean }[] }) {
	return (
		<ul className={cn(s.base, s.stack)}>
			{items.map(({ task, done }) => (
				<li className={s.line} key={task}>
					{done ? (
						<CheckboxFillIcon className={cn(s.ink, s.blue)} />
					) : (
						<SquareIcon className={s.muted} />
					)}
					<span className="sr-only">{done ? "Done" : "To do"}</span>
					<bdi>{task}</bdi>
				</li>
			))}
		</ul>
	);
}

export function GitHubIssueCard({
	issue,
	subIssues,
	register = "native",
}: {
	issue: GitHubIssue;
	subIssues?: readonly GitHubIssue[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.frame)}>
			<div className={cn(s.stack, s.box, s.pad, register === "compact" && s.compact)}>
				<GitHubHeading
					work={{
						title: issue.title,
						repository: issue.repository,
						reference: `#${issue.number}`,
						state: workState(issue),
					}}
					register={register}
				/>
				<div className={cn(s.group, p.meta)}>
					<span className={s.muted}>
						<bdi className={s.at}>{issue.author}</bdi> opened {issue.when}
					</span>
					<GitHubWorkLabels work={issue} />
				</div>
				{issue.body !== undefined && (
					<p className={p.meta} dir="auto">
						{issue.body}
					</p>
				)}
				{subIssues && <GitHubSubIssues items={subIssues} register={register} />}
			</div>
		</div>
	);
}

export type GitHubProjectItem = (GitHubWorkData | { kind: "draft"; title: string }) & {
	assignees?: readonly GitHubActor[];
};
export function GitHubProjectCard({
	item,
	register = "native",
}: {
	item: GitHubProjectItem;
	register?: Register;
}) {
	const state = item.kind === "draft" ? project.DRAFT : workState(item);
	const { assignees } = item;
	return (
		<div className={cn(s.base, s.box, p.card, register === "compact" && s.compact)}>
			<div className={s.stack}>
				<div className={s.group}>
					<State state={state} register="compact" />
					{item.kind !== "draft" && (
						<small className={s.muted}>
							<bdi>
								{item.repository}#{item.number}
							</bdi>
						</small>
					)}
					{assignees && assignees.length > 0 && (
						<span className={s.line}>
							<span className="sr-only">Assignees</span>
							<GitHubAvatars actors={assignees} register="compact" />
						</span>
					)}
				</div>
				<bdi>{item.title}</bdi>
				{item.kind !== "draft" && (
					<div className={s.line}>
						<GitHubWorkLabels work={item} />
					</div>
				)}
			</div>
		</div>
	);
}

export interface GitHubColumn {
	status: keyof typeof planning;
	items: readonly GitHubProjectItem[];
}
export function GitHubProject({
	name,
	columns,
	register = "native",
}: {
	name: string;
	columns: readonly GitHubColumn[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, s.frame)}>
			<div className={s.group}>
				<ProjectIcon />
				<b>{name}</b>
			</div>
			<div className={p.board} data-compact={register === "compact" || undefined}>
				{columns.map((column) => (
					<div className={cn(s.column, s.stack, p.lane)} key={column.status}>
						<div className={s.group}>
							<State state={planning[column.status]} register={register} />
							<Counter count={column.items.length} />
						</div>
						{column.items.map((item) => (
							<GitHubProjectCard
								key={item.kind === "draft" ? item.title : `${item.repository}#${item.number}`}
								item={item}
								register={register}
							/>
						))}
					</div>
				))}
			</div>
		</div>
	);
}

export interface GitHubDiscussionData {
	category: string;
	title: string;
	number: number;
	upvotes: number;
	question: GitHubCommentData;
	answer?: GitHubCommentData;
	markedBy?: string;
}
export function GitHubDiscussion({
	topic,
	register = "native",
}: {
	topic: GitHubDiscussionData;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			<div className={s.group}>
				<CommentDiscussionIcon />
				<span>{topic.category}</span>
				<span className={s.pill}>
					<TriangleUpIcon />
					{topic.upvotes}
				</span>
				<State
					state={topic.answer ? discussion.ANSWERED : discussion.UNANSWERED}
					register={register}
				/>
			</div>
			<b>
				{topic.title} <span className={s.muted}>#{topic.number}</span>
			</b>
			<GitHubComment comment={topic.question} register={register} />
			{topic.answer && (
				<div className={cn(s.stack, p.answer)}>
					<div className={s.line}>
						<CheckCircleFillIcon className={cn(s.ink, s.green)} />
						<b>Answer</b>
						{topic.markedBy !== undefined && (
							<>
								{" "}
								marked by <bdi>{topic.markedBy}</bdi>
							</>
						)}
					</div>
					<GitHubComment comment={topic.answer} register={register} />
				</div>
			)}
		</div>
	);
}

export interface GitHubReleaseData {
	title: string;
	tag: string;
	state: keyof typeof releases;
	actor: GitHubActor;
	sha: string;
	notes: readonly string[];
	assets?: readonly string[];
}
export function GitHubRelease({
	release,
	register = "native",
}: {
	release: GitHubReleaseData;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.box, register === "compact" && s.compact)}>
			<div className={cn(s.pad, s.stack)}>
				<div className={s.group}>
					<b className={p.release}>{release.title}</b>
					<State state={releases[release.state]} register={register} />
				</div>
				<div className={cn(s.group, s.muted)}>
					<GitHubIdentity actor={release.actor} register="compact" />
					<TagIcon />
					<bdi>{release.tag}</bdi>
					<code>{release.sha}</code>
				</div>
				<ul className={p.notes}>
					{release.notes.map((note) => (
						<li key={note}>{note}</li>
					))}
				</ul>
			</div>
			{release.assets && (
				<div className={cn(s.stack, s.head)}>
					<div className={s.line}>
						Assets <Counter count={release.assets.length} />
					</div>
					{release.assets.map((file) => (
						<div key={file} className={s.link}>
							<RepoIcon />
							{file}
						</div>
					))}
				</div>
			)}
		</div>
	);
}

export function GitHubLabels({ labels }: { labels: readonly GitHubTag[] }) {
	return (
		<span className={cn(s.base, s.line)}>
			{labels.map((label) => (
				<RepositoryLabel key={label.name} label={label} />
			))}
		</span>
	);
}
