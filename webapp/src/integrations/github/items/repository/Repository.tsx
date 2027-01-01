import {
	BellIcon,
	CheckIcon,
	DiffAddedIcon,
	DiffModifiedIcon,
	DiffRemovedIcon,
	DiffRenamedIcon,
	EyeIcon,
	FileCodeIcon,
	FileDirectoryFillIcon,
	GitBranchIcon,
	GitCommitIcon,
	InboxIcon,
	RepoForkedIcon,
	RepoIcon,
	RepoLockedIcon,
	StarFillIcon,
	StarIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Counter } from "@/integrations/github/components/Counter";
import { GitHubAvatars, type GitHubActor } from "@/integrations/github/components/Identity";
import { Label as Badge } from "@/integrations/github/components/Label";
import { Notification, type NotificationData } from "@/integrations/github/components/Notification";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import { branch, signature } from "@/integrations/github/components/states";
import { metrics } from "@/integrations/github/foundations/metrics";
import { formatNumber } from "@/lib/numbers";
import s from "@/integrations/github/foundations/Primer.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

export interface GitHubRepositoryData {
	name: string;
	visibility?: "Private" | "Public" | "Internal";
	description?: string;
	language?: string;
	stars?: number;
	forks?: number;
	watchers?: number;
	starred?: boolean;
}
export function GitHubRepository({
	repository,
	register = "native",
}: {
	repository: GitHubRepositoryData;
	register?: Register;
}) {
	const { name, visibility, description, language, stars, forks, watchers, starred } = repository;
	const Icon = visibility === "Private" ? RepoLockedIcon : RepoIcon;
	const Star = starred === true ? StarFillIcon : StarIcon;
	return (
		<div className={cn(s.base, s.stack, register === "compact" ? s.compact : [s.box, s.pad])}>
			<div className={s.group}>
				<Icon />
				<bdi dir="ltr" className={s.link}>
					{name}
				</bdi>
				{visibility && <Badge text={visibility} tone="secondary" />}
			</div>
			{description !== undefined && (
				<p dir="auto" className={s.muted}>
					{description}
				</p>
			)}
			<small className={cn(s.group, s.muted)}>
				{language !== undefined && <span>{language}</span>}
				{stars !== undefined && (
					<span className={s.line}>
						<Star className={starred === true ? cn(s.ink, s.amber) : undefined} />{" "}
						{formatNumber(stars)} stars
						{starred === true && <span className="sr-only">, starred</span>}
					</span>
				)}
				{forks !== undefined && (
					<span className={s.line}>
						<RepoForkedIcon /> {formatNumber(forks)} forks
					</span>
				)}
				{watchers !== undefined && (
					<span className={s.line}>
						<EyeIcon /> {formatNumber(watchers)} watching
					</span>
				)}
			</small>
		</div>
	);
}

export interface GitHubCommitData {
	authors: readonly GitHubActor[];
	subject: string;
	sha: string;
	when: string;
	signature?: keyof typeof signature;
}
export function GitHubCommit({
	commit,
	register = "native",
}: {
	commit: GitHubCommitData;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.group, register === "compact" && s.compact)}>
			<GitCommitIcon className={s.muted} />
			<div className={cn(s.grow, s.stack)}>
				<bdi className={s.at}>{commit.subject}</bdi>
				<small className={cn(s.line, s.muted)}>
					<GitHubAvatars actors={commit.authors} register="compact" />
					{commit.authors.map((a) => a.login).join(" and ")} committed {commit.when}
				</small>
			</div>
			{commit.signature && <State state={signature[commit.signature]} register={register} />}
			<code className={s.link}>{commit.sha}</code>
		</div>
	);
}

export function GitHubBranchRow({
	name,
	states,
	comparison,
	register = "native",
}: {
	name: string;
	states: readonly (keyof typeof branch)[];
	comparison?: { ahead: number; behind: number };
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.group, register === "compact" && s.compact)}>
			<GitBranchIcon />
			<GitHubBranch name={name} />
			{states.map((state) => (
				<State key={state} state={branch[state]} register={register} />
			))}
			{comparison && (
				<small className={s.muted}>
					{comparison.behind} behind · {comparison.ahead} ahead
				</small>
			)}
		</div>
	);
}

const changes = {
	Added: { icon: DiffAddedIcon, tone: s.green },
	Removed: { icon: DiffRemovedIcon, tone: s.red },
	Modified: { icon: DiffModifiedIcon, tone: s.amber },
	Renamed: { icon: DiffRenamedIcon, tone: s.blue },
};
export type GitHubFile =
	| { name: string; depth: number; kind: "directory" }
	| { name: string; depth: number; kind: "file"; change?: keyof typeof changes; viewed?: boolean };
export function GitHubFiles({
	files,
	register = "native",
}: {
	files: readonly GitHubFile[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack, register === "compact" && s.compact)}>
			{files.map((file, i) => {
				const folder = file.kind === "directory";
				const status = !folder && file.change ? changes[file.change] : undefined;
				const Icon = folder ? FileDirectoryFillIcon : FileCodeIcon;
				return (
					<div className={cn(s.group, w.file)} key={i} style={{ "--depth": file.depth }}>
						<Icon className={folder ? cn(s.ink, s.blue) : s.muted} />
						<bdi className={s.grow} dir="ltr">
							{file.name}
						</bdi>
						{!folder && file.viewed === true && <CheckIcon aria-label="Viewed" />}
						{!folder && status && (
							<status.icon aria-label={file.change} className={cn(s.ink, status.tone)} />
						)}
					</div>
				);
			})}
		</div>
	);
}

export function GitHubInbox({
	items,
	register = "native",
}: {
	items: readonly NotificationData[];
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.box, register === "compact" && s.compact)}>
			<div className={cn(s.head, s.group)}>
				<BellIcon />
				<b>Inbox</b>
				<Counter count={items.filter((item) => item.unread).length} />
			</div>
			{items.length === 0 && (
				<div className={cn(s.pad, s.group)}>
					<InboxIcon />
					All caught up
				</div>
			)}
			{items.map((item) => (
				<Notification
					key={item.work.repository + item.work.number}
					item={item}
					register={register}
				/>
			))}
		</div>
	);
}

export interface GitHubMergedBranch {
	base: string;
	head: string;
	parent: string;
	commits: readonly [string, ...string[]];
	merge: string;
}

/** One branch from its fork point to a two-parent merge commit. */
export function GitHubBranchHistory({
	history,
	register = "native",
}: {
	history: GitHubMergedBranch;
	register?: Register;
}) {
	const { base, head, parent, commits, merge } = history;
	const compact = register === "compact";
	const spacing = 44;
	const last = spacing * (commits.length + 1);
	return (
		<figure className={cn(s.base, s.stack, compact ? s.compact : [s.box, s.pad])}>
			<figcaption className={s.line}>
				<GitHubBranch name={head} /> merged into <GitHubBranch name={base} />
			</figcaption>
			<div className={w.history} dir="ltr">
				<svg
					aria-hidden="true"
					viewBox={`-12 0 ${last + 24} 58`}
					width={last + 24}
					height={compact ? metrics.historyCompact : metrics.history}
					fill="none"
					stroke="currentColor"
					strokeWidth="2"
				>
					<path d={`M0 14H${last}`} className={s.muted} />
					<g className={cn(s.ink, s.green)}>
						<path
							d={`M0 14 C24 14 20 44 44 44 H${last - 44} C${last - 20} 44 ${last - 24} 14 ${last} 14`}
						/>
						{commits.map((sha, i) => (
							<circle key={sha} cx={(i + 1) * spacing} cy="44" r="5" fill="currentColor" />
						))}
					</g>
					<circle cx="0" cy="14" r="5" fill="currentColor" />
					<circle cx={last} cy="14" r="6" fill="currentColor" className={cn(s.ink, s.purple)} />
				</svg>
			</div>
			<small className={cn(s.group, s.muted)} dir="ltr">
				<span className={s.line}>
					Base <code>{parent}</code>
				</span>
				{commits.map((sha) => (
					<span key={sha} className={s.line}>
						<GitCommitIcon className={cn(s.ink, s.green)} />
						<code>{sha}</code>
					</span>
				))}
				<span className={s.line}>
					Merge <code className={cn(s.ink, s.purple)}>{merge}</code>
				</span>
			</small>
		</figure>
	);
}
