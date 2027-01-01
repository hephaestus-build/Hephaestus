import {
	ChecklistIcon,
	CommentDiscussionIcon,
	CommentIcon,
	FileDiffIcon,
	GitCommitIcon,
	RepoIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { ScrollArea } from "@/components/ui/scroll-area";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Counter } from "@/integrations/github/components/Counter";
import { GitHubDiffStat, type GitHubDiffStatData } from "@/integrations/github/components/Diff";
import { GitHubAvatars, type GitHubActor } from "@/integrations/github/components/Identity";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { RepositoryLabel, type GitHubTag } from "@/integrations/github/components/RepositoryLabel";
import { State } from "@/integrations/github/components/State";
import {
	issues,
	pulls,
	type GitHubSignal,
	issueReasons,
	merge,
} from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import type { GitHubIssueTypeData } from "@/integrations/github/items/issue/issue-colors";
import { GitHubIssueType } from "@/integrations/github/items/issue/IssueType";
import { formatNumber } from "@/lib/numbers";
import w from "./Work.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

interface WorkTitle {
	title: string;
	reference?: string;
	state?: GitHubSignal;
	repository?: string;
}
export function GitHubHeading({
	work,
	register = "native",
}: {
	work: WorkTitle;
	register?: Register;
}) {
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.stack, compact && s.compact)}>
			{work.repository !== undefined && (
				<div className={cn(s.line, s.muted)}>
					<RepoIcon />
					<bdi dir="ltr">{work.repository}</bdi>
				</div>
			)}
			<div className={compact ? w.smallTitle : w.title}>
				<bdi>{work.title}</bdi>
				{work.reference !== undefined && (
					<>
						{" "}
						<bdi dir="ltr" className={w.number}>
							{work.reference}
						</bdi>
					</>
				)}
			</div>
			{work.state && <State state={work.state} register={register} />}
		</div>
	);
}

interface Common {
	title: string;
	number: number;
	repository: string;
	author: string;
	when: string;
	body?: string;
	labels?: readonly GitHubTag[];
	participants?: readonly GitHubActor[];
	assignees?: readonly GitHubActor[];
	comments?: number;
}
export type GitHubIssue = Common & {
	kind: "issue";
	state: keyof typeof issues | Exclude<keyof typeof issueReasons, "REOPENED">;
	type?: GitHubIssueTypeData;
};
export type GitHubPull = Common & {
	kind: "pull";

	base: string;
	head: string;
	commitCount: number;
	changes?: GitHubDiffStatData;
	files?: number;
	checkCount?: number;
} & (
		| { state: "MERGED"; mergedBy: string }
		| { state: Exclude<keyof typeof pulls, "MERGED"> | "QUEUED" }
	);
export type GitHubWorkData = GitHubIssue | GitHubPull;

export function workState(work: GitHubWorkData): GitHubSignal {
	if (work.kind === "pull") {
		return work.state === "QUEUED" ? merge.QUEUED : pulls[work.state];
	}
	return work.state === "OPEN" || work.state === "CLOSED"
		? issues[work.state]
		: issueReasons[work.state];
}

export function GitHubWorkLabels({ work }: { work: GitHubWorkData }) {
	return (
		<>
			{work.kind === "issue" && work.type && <GitHubIssueType type={work.type} />}
			{work.labels?.map((tag) => (
				<RepositoryLabel key={tag.name} label={tag} />
			))}
		</>
	);
}

function Branches({ work }: { work: GitHubPull }) {
	const verb = work.state === "CLOSED" ? "wanted to merge" : "wants to merge";
	return (
		<span className={cn(s.line, s.muted)}>
			<bdi className={s.at}>{work.state === "MERGED" ? work.mergedBy : work.author}</bdi>
			{work.state === "MERGED" ? "merged" : verb} {formatNumber(work.commitCount)}{" "}
			{work.commitCount === 1 ? "commit" : "commits"} into <GitHubBranch name={work.base} /> from{" "}
			<GitHubBranch name={work.head} />
		</span>
	);
}

export function GitHubPullHeader({
	work,
	tab = "Conversation",
	register = "native",
}: {
	work: GitHubPull;
	tab?: "Conversation" | "Commits" | "Checks" | "Files changed";
	register?: Register;
}) {
	const tabs = [
		{ icon: CommentDiscussionIcon, name: "Conversation", count: work.comments },
		{ icon: GitCommitIcon, name: "Commits", count: work.commitCount },
		{ icon: ChecklistIcon, name: "Checks", count: work.checkCount },
		{ icon: FileDiffIcon, name: "Files changed", count: work.files },
	];
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.frame)}>
			<div className={cn(s.stack, compact && s.compact)}>
				<GitHubHeading
					work={{ title: work.title, reference: `#${work.number}`, repository: work.repository }}
					register={register}
				/>
				<div className={s.group}>
					<State state={workState(work)} register={register} />
					<div className={s.grow}>
						<Branches work={work} />
					</div>
				</div>
				<ScrollArea
					type="auto"
					role="group"
					aria-label="Pull request views"
					className={w.rail}
					viewportClassName={w.viewport}
				>
					<div className={w.tabRow} data-compact={compact || undefined}>
						<CurrentList kind="page" currentId={tab} className={w.tabs}>
							{tabs.map(({ icon: Icon, name, count }) => (
								<CurrentListItem itemId={name} key={name}>
									<Icon aria-hidden size={compact ? metrics.small : metrics.icon} />
									{name}
									{count !== undefined && <Counter count={count} />}
								</CurrentListItem>
							))}
						</CurrentList>
						{work.changes && (
							<span className={s.end}>
								<GitHubDiffStat changes={work.changes} />
							</span>
						)}
					</div>
				</ScrollArea>
			</div>
		</div>
	);
}

export function GitHubWorkRow({
	work,
	repository,
	register = "native",
}: {
	work: GitHubWorkData;
	repository?: string;
	register?: Register;
}) {
	const state = workState(work);
	const Icon = state.icon;
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.row, compact && s.compact, compact && w.tight)}>
			<Icon
				size={metrics.icon}
				className={cn(w.leading, state.ink)}
				aria-label={[state.noun, state.label].join(" ")}
			/>
			<div className={cn(s.stack, s.grow, w.summary)}>
				<div className={s.line}>
					<bdi className={compact ? s.at : w.subject}>{work.title}</bdi>
					<GitHubWorkLabels work={work} />
				</div>
				<small className={cn(s.line, s.muted)}>
					<bdi dir="ltr">
						{repository === work.repository ? null : work.repository}#{work.number}
					</bdi>{" "}
					·{" "}
					<span>
						<bdi>{work.author}</bdi> opened {work.when}
					</span>
					{work.state !== "OPEN" && <span className={state.ink}>· {state.label}</span>}
				</small>
			</div>
			{(work.assignees?.length ?? 0) > 0 || work.comments !== undefined ? (
				<div className={cn(s.group, s.muted)}>
					{work.assignees && work.assignees.length > 0 && (
						<span className={s.line}>
							<span className="sr-only">Assignees </span>
							<GitHubAvatars actors={work.assignees} register="compact" />
						</span>
					)}
					{work.comments !== undefined && (
						<span className={s.line}>
							<CommentIcon />
							<b>{formatNumber(work.comments)}</b>
							<span className="sr-only">comments</span>
						</span>
					)}
				</div>
			) : null}
		</div>
	);
}

export function GitHubPreviewTitle({
	title,
	reference,
	repository,
	when,
}: {
	title: string;
	reference?: string;
	repository?: string;
	when?: string;
}) {
	return (
		<>
			{repository !== undefined && (
				<small className={cn(s.line, s.muted)}>
					<RepoIcon />
					<bdi dir="ltr">{repository}</bdi>
					{when !== undefined && <> · {when}</>}
				</small>
			)}
			<div>
				<bdi className={w.subject}>{title}</bdi>
				{reference !== undefined && (
					<>
						{" "}
						<bdi dir="ltr" className={s.muted}>
							{reference}
						</bdi>
					</>
				)}
			</div>
		</>
	);
}
export function GitHubHovercard({
	work,
	register = "native",
}: {
	work: GitHubWorkData;
	register?: Register;
}) {
	const state = workState(work);
	const compact = register === "compact";
	return (
		<div className={cn(s.base, s.stack, compact ? s.compact : s.hover)}>
			<GitHubPreviewTitle
				title={work.title}
				reference={`#${work.number}`}
				repository={work.repository}
				when={work.when}
			/>
			<div className={s.line}>
				<State state={state} register={register} />
				<GitHubWorkLabels work={work} />
			</div>
			{work.body !== undefined && <p dir="auto">{work.body}</p>}
			{work.kind === "pull" && <Branches work={work} />}
			<small className={cn(s.group, w.rule, s.muted)}>
				<span>
					Opened by <bdi className={s.at}>{work.author}</bdi>
				</span>
				{work.participants && (
					<span className={s.end}>
						<span className="sr-only">Participants</span>
						<GitHubAvatars actors={work.participants} register="compact" />
					</span>
				)}
			</small>
		</div>
	);
}
