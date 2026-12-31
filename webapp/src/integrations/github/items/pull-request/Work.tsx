import {
	ChecklistIcon,
	CommentDiscussionIcon,
	FileDiffIcon,
	GitCommitIcon,
	RepoIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { ScrollArea } from "@/components/ui/scroll-area";
import type { Register } from "@/integrations/define-integration";
import { Counter } from "@/integrations/github/components/Counter";
import { GitHubDiffStat, type GitHubDiffStatData } from "@/integrations/github/components/Diff";
import type { GitHubActor } from "@/integrations/github/components/Identity";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import type { GitHubTag } from "@/integrations/github/components/RepositoryLabel";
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
