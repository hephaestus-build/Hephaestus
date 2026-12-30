import {
	ChecklistIcon,
	CommentDiscussionIcon,
	FileDiffIcon,
	RepoIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { useState } from "react";
import { flushSync } from "react-dom";
import type { GitHubDetail, ProviderReference, WorkChanges } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { CopyButton } from "@/components/ui/copy-button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useNow } from "@/hooks/use-now";
import type { ItemParts } from "@/integrations/define-integration";
import { adapter } from "@/integrations/github/artwork";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import { GitHubReviewers } from "@/integrations/github/items/pull-request/MergeBox";
import { GitHubFiles, type GitHubFile } from "@/integrations/github/items/repository/Repository";
import { ArrivalTarget } from "@/integrations/items/ArrivalTarget";
import { filePart } from "@/integrations/items/item-part";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { commentLine, ReviewLines, type LineNotes } from "@/integrations/items/scm-conversation";
import { reviewThreads, useReviewLines } from "@/integrations/items/ScmContent";
import { displayHost } from "@/integrations/registry";
import { address } from "@/lib/external-address";
import { isAvailableReference, isRemovedReference } from "@/lib/item-reference";
import { firstNonBlank, hasText } from "@/lib/text";
import { GitHubComment } from "./Comment";
import { Counter } from "./Counter";
import { GitHubDiff, GitHubDiffStat, GitHubReviewThread } from "./Diff";
import { GitHubAvatars, type GitHubActor } from "./Identity";
import { GitHubBranch, GitHubReference } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";
import { decisions, pulls, unseen } from "./states";
import { Timestamp } from "./Timestamp";
import { sidebarParts } from "./work-sidebar";

import p from "./WorkPage.module.css";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";
import r from "@/integrations/github/items/pull-request/Checks.module.css";
import w from "@/integrations/github/items/pull-request/Work.module.css";

/** A comment keeps its place in the thread when the tool no longer names who wrote it. */
export function commentAuthor(person: ProviderReference | undefined): GitHubActor {
	if (isAvailableReference(person)) {
		const login = firstNonBlank(person.nativeLabel, person.title);
		if (login !== undefined) {
			return {
				kind: "person",
				login,
				name: person.title,
				avatar: address(person.avatarUrl)?.href,
			};
		}
	}
	return {
		kind: "unknown",
		login: isRemovedReference(person) ? "Removed account" : "Unknown account",
	};
}

function useThreads(detail: GitHubDetail, onNavigate?: () => void, threadId?: string) {
	const now = new Date(useNow());
	const changes = detail.work.type === "PULL_REQUEST" ? detail.changes : undefined;
	const { findings, context } = useReviewLines(changes, undefined, () => null, onNavigate);
	const threads = reviewThreads(
		threadId === undefined
			? detail
			: {
					...detail,
					discussions: {
						...detail.discussions,
						threads: detail.discussions.threads.filter(
							(thread) => thread.id === threadId || commentLine(changes, thread) !== undefined,
						),
					},
				},
		findings,
		({ anchor, comments, outdated, resolved }, line) => {
			const replies = comments.map(({ author, body, createdAt, url }) => ({
				author: commentAuthor(author),
				when: <Timestamp at={createdAt} asOf={now} />,
				whenUrl: url,
				body,
			}));
			if (!anchor) {
				return (
					<>
						{replies.map((comment, index) => (
							<GitHubComment key={comments[index]?.id} comment={comment} />
						))}
					</>
				);
			}
			return (
				<GitHubReviewThread
					inline={line !== undefined}
					thread={{
						location: anchor.path,
						anchor: {
							side: anchor.side === "LEFT" ? "OLD" : "NEW",
							line: anchor.line,
							startLine: anchor.startLine,
						},
						comments: replies,
						outdated: outdated === true || (line === undefined && anchor.sha !== changes?.headSha),
						resolution: resolved === undefined ? undefined : { resolved },
					}}
				/>
			);
		},
	);
	return { ...threads, context, now };
}

function people(detail: GitHubDetail) {
	const seen = new Map<string, GitHubActor>();
	const { author, reviewers } = detail.work;
	const admitted: (ProviderReference | undefined)[] = [
		author?.reference,
		...detail.discussions.threads.flatMap((thread) =>
			thread.comments.map((comment) => comment.author),
		),
		...(reviewers ?? []).flatMap(({ state, user }) =>
			state === "REQUESTED" ? [] : [user.reference],
		),
	];
	for (const person of admitted) {
		if (isAvailableReference(person) && !seen.has(person.id)) {
			seen.set(person.id, commentAuthor(person));
		}
	}
	return [...seen.values()];
}

const kinds = new Map<string, "Added" | "Removed" | "Renamed">([
	["added", "Added"],
	["removed", "Removed"],
	["deleted", "Removed"],
	["renamed", "Renamed"],
]);
function tree(files: readonly { path: string; status: string }[]) {
	const rows: GitHubFile[] = [];
	const open: string[] = [];
	for (const { path, status } of files) {
		const folders = path.split("/");
		const name = folders.pop() ?? path;
		const shared = open.findIndex((folder, index) => folder !== folders[index]);
		open.length = shared === -1 ? Math.min(open.length, folders.length) : shared;
		for (const folder of folders.slice(open.length)) {
			rows.push({ kind: "directory", name: folder, depth: open.length });
			open.push(folder);
		}
		rows.push({
			kind: "file",
			name,
			depth: open.length,
			change: kinds.get(status.toLowerCase()) ?? "Modified",
		});
	}
	return rows;
}

export interface WorkPageProps extends ItemParts {
	detail: GitHubDetail;
}
type Shown = Pick<WorkPageProps, "detail" | "reference"> & { now: Date };

/** GitHub words it by state. The tool does not report who merged, so the author keeps the verb. */
function StateLine({ detail, reference, now }: Shown) {
	const { work, sourceBranch, targetBranch } = detail;
	const author = work.author?.reference;
	const login = isAvailableReference(author)
		? firstNonBlank(author.nativeLabel, author.title, work.author?.login)
		: undefined;
	const who = login !== undefined && (
		<ProviderLink href={isAvailableReference(author) ? author.url : undefined}>
			<bdi className={s.at}>{login}</bdi>
		</ProviderLink>
	);
	if (work.type !== "PULL_REQUEST") {
		return who === false ? null : (
			<span className={cn(s.line, s.muted)}>
				{who} opened this issue
				{work.createdAt && <Timestamp at={work.createdAt} asOf={now} />}
			</span>
		);
	}
	const code = reference.state?.code;
	let verb = code === "CLOSED" ? "wanted to merge" : "wants to merge";
	if (code === "MERGED") {
		verb = "opened this pull request, which was merged";
	}
	const hasSource = hasText(sourceBranch);
	const hasTarget = hasText(targetBranch);
	const branches = hasSource || hasTarget;
	if (who === false && !branches) {
		return null;
	}
	return (
		<span className={cn(s.line, s.muted)}>
			{who}
			{who !== false && (branches ? ` ${verb} ` : " opened this pull request")}
			{hasTarget && (
				<>
					into <GitHubBranch name={targetBranch} />
				</>
			)}
			{hasSource && (
				<>
					{" "}
					from <GitHubBranch name={sourceBranch} />
				</>
			)}
		</span>
	);
}

function Header({
	detail,
	reference,
	now,
	level,
	asOf,
	open,
}: Shown & Pick<WorkPageProps, "level" | "asOf" | "open">) {
	const { work } = detail;
	const Title = level === 2 ? "h1" : "h2";
	const { place, origin, state: stored } = reference;
	const host = displayHost(origin.provider, origin.host);
	const repository = isAvailableReference(place)
		? firstNonBlank(place.nativeLabel, place.title)
		: undefined;
	const kind = work.type === "PULL_REQUEST" ? "scm.pull_request" : "scm.issue";
	const draft = work.type === "PULL_REQUEST" && work.isDraft && stored?.code === "OPEN";
	const state = draft
		? pulls.DRAFT
		: stored && (adapter.state(kind, stored.code) ?? { ...unseen, label: stored.name });
	return (
		<header className={s.stack}>
			<div className={cn(s.group, s.muted)}>
				{repository !== undefined && (
					<span className={s.line}>
						<RepoIcon aria-hidden />
						{hasText(host) && (
							<>
								<bdi dir="ltr">{host}</bdi>
								<span aria-hidden>/</span>
							</>
						)}
						<ProviderLink href={isAvailableReference(place) ? place.url : undefined}>
							<bdi dir="ltr">{repository}</bdi>
						</ProviderLink>
					</span>
				)}
				<span className={cn(s.end, s.line)}>
					<small>
						As of <Timestamp at={asOf} asOf={now} />
					</small>
					{open}
				</span>
			</div>
			<Title className={w.title}>
				<bdi>{reference.title}</bdi>{" "}
				<bdi dir="ltr" className={w.number}>
					{reference.nativeLabel}
				</bdi>
			</Title>
			<div className={s.group}>
				{state && <State state={state} />}
				<StateLine detail={detail} reference={reference} now={now} />
			</div>
		</header>
	);
}

function Aside({ detail, level, links }: Pick<WorkPageProps, "detail" | "level" | "links">) {
	const side = sidebarParts(detail);
	const participants = people(detail);
	const Heading = `h${level}` as const;
	const reviewers = side?.people ?? [];
	const labels = side?.labels ?? [];
	if (reviewers.length === 0 && labels.length === 0 && participants.length === 0 && !links) {
		return null;
	}
	return (
		<div className={cn(c.sidebar, s.stack)}>
			{reviewers.length > 0 && <GitHubReviewers people={reviewers} level={level} />}
			{labels.length > 0 && (
				<div className={s.stack}>
					<Heading className={r.title}>Labels</Heading>
					<div className={s.line}>
						{labels.map(({ id, ...label }) => (
							<RepositoryLabel key={id} label={label} />
						))}
					</div>
				</div>
			)}
			{participants.length > 0 && (
				<div className={s.stack}>
					<Heading className={r.title}>Participants</Heading>
					<GitHubAvatars actors={participants} />
				</div>
			)}
			{links && <div className={s.stack}>{links}</div>}
		</div>
	);
}

/** Review decision and checks, as GitHub ends the timeline of an open pull request. */
function MergeBox({ detail, reference }: Pick<WorkPageProps, "detail" | "reference">) {
	const { type, checks, reviewDecision } = detail.work;
	if (type !== "PULL_REQUEST" || reference.state?.code !== "OPEN") {
		return null;
	}
	const overall = checks && adapter.state("scm.check_rollup", checks);
	if (!reviewDecision && !overall) {
		return null;
	}
	return (
		<div className={cn(s.box, r.panel)}>
			{reviewDecision && (
				<div className={s.stack}>
					<State state={decisions[reviewDecision]} />
				</div>
			)}
			{overall && (
				<div className={s.stack}>
					<State state={overall} />
				</div>
			)}
		</div>
	);
}

function ChecksPanel({ detail }: Pick<WorkPageProps, "detail">) {
	const side = sidebarParts(detail);
	const { headSha, commitUrl } = detail;
	return (
		<>
			{side?.latestCommit !== undefined && (
				<div className={s.group}>
					Latest commit
					<ProviderLink href={commitUrl}>
						<GitHubReference place={{ kind: "commit", sha: side.latestCommit.slice(0, 7) }} />
					</ProviderLink>
					<CopyButton value={side.latestCommit} aria-label="Copy commit hash" />
				</div>
			)}
			{side?.snapshot && (
				<GitHubChecks
					snapshot={side.snapshot}
					headSha={headSha}
					commitUrl={headSha === side.snapshot.sha ? commitUrl : undefined}
				/>
			)}
		</>
	);
}

function FilesPanel({
	detail,
	changes,
	notes,
	density,
	partLink,
}: Pick<WorkPageProps, "detail" | "density" | "partLink"> & {
	changes: WorkChanges;
	notes: LineNotes;
}) {
	return (
		<>
			<div className={cn(s.group, s.muted)}>
				<GitHubReference place={{ kind: "commit", sha: changes.baseSha.slice(0, 7) }} />
				<span aria-hidden>→</span>
				<span className="sr-only">to</span>
				<ProviderLink href={changes.headSha === detail.headSha ? detail.commitUrl : undefined}>
					<GitHubReference place={{ kind: "commit", sha: changes.headSha.slice(0, 7) }} />
				</ProviderLink>
				{changes.partial && <span>Only some changes are available.</span>}
			</div>
			{changes.files.length > 0 && (
				<div className={c.files} data-compact={density === "level" || undefined}>
					<div className={cn(s.box, c.tree)}>
						<GitHubFiles files={tree(changes.files)} />
					</div>
					<GitHubFilesChanged
						files={changes.files}
						notes={notes}
						fileLink={partLink && ((path) => partLink(`file:${path}`))}
					/>
				</div>
			)}
		</>
	);
}

/** A pull request or an issue in GitHub's order: title, state, views, timeline and side column. */
export function WorkPage({
	detail,
	reference,
	level,
	density,
	asOf,
	review,
	links,
	history,
	open,
	partLink,
}: WorkPageProps) {
	const [view, setView] = useState("conversation");
	// The files must be on screen before the page scrolls to a cited line.
	const { notes, unplaced, partial, context, now } = useThreads(detail, () => {
		flushSync(() => setView("files"));
	});
	const { work, body } = detail;
	const changes = work.type === "PULL_REQUEST" ? detail.changes : undefined;
	const side = sidebarParts(detail);
	const hasChecks = side?.snapshot !== undefined || side?.latestCommit !== undefined;
	const Heading = `h${level}` as const;
	const aside = <Aside detail={detail} level={level} links={links} />;
	const conversation = (
		<div className={p.columns}>
			<div className={cn(s.stack, c.conversation)}>
				<Heading className="sr-only">Description</Heading>
				<GitHubComment
					comment={{
						author: commentAuthor(work.author?.reference),
						when: work.createdAt && <Timestamp at={work.createdAt} asOf={now} />,
						body: hasText(body) ? (
							<ArrivalTarget part="DESCRIPTION" id="description">
								<div className={UNTRUSTED_MARKDOWN_PROSE}>
									<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{body}</UntrustedMarkdown>
								</div>
							</ArrivalTarget>
						) : (
							""
						),
					}}
				/>
				<ReviewLines value={context}>{review}</ReviewLines>
				{partial && <p className={s.muted}>Only some comments are available.</p>}
				{unplaced}
				{history}
				<MergeBox detail={detail} reference={reference} />
			</div>
			{aside}
		</div>
	);
	return (
		<article className={cn(s.base, s.frame, s.stack)}>
			<Header
				detail={detail}
				reference={reference}
				now={now}
				level={level}
				asOf={asOf}
				open={open}
			/>
			{work.type === "PULL_REQUEST" ? (
				<Tabs
					value={view}
					onValueChange={(value) => setView(value ?? "conversation")}
					className={p.views}
				>
					<div className={p.viewRow}>
						<TabsList variant="line" aria-label="Pull request views">
							<TabsTrigger value="conversation">
								<CommentDiscussionIcon aria-hidden />
								Conversation
							</TabsTrigger>
							{hasChecks && (
								<TabsTrigger value="checks">
									<ChecklistIcon aria-hidden />
									Checks
									{side.snapshot?.complete === true && (
										<Counter count={side.snapshot.runs.length} />
									)}
								</TabsTrigger>
							)}
							{changes && (
								<TabsTrigger value="files">
									<FileDiffIcon aria-hidden />
									Files changed
									{detail.changedFiles !== undefined && <Counter count={detail.changedFiles} />}
								</TabsTrigger>
							)}
						</TabsList>
						{detail.additions !== undefined && detail.deletions !== undefined && (
							<GitHubDiffStat
								changes={{ additions: detail.additions, deletions: detail.deletions }}
							/>
						)}
					</div>
					<TabsContent value="conversation" keepMounted>
						{conversation}
					</TabsContent>
					{hasChecks && (
						<TabsContent value="checks" keepMounted className={s.stack}>
							<ChecksPanel detail={detail} />
						</TabsContent>
					)}
					{changes && (
						<TabsContent value="files" keepMounted className={s.stack}>
							<FilesPanel
								detail={detail}
								changes={changes}
								notes={notes}
								density={density}
								partLink={partLink}
							/>
						</TabsContent>
					)}
				</Tabs>
			) : (
				conversation
			)}
		</article>
	);
}

/** One file of the changes, or the lines around one line of it, with their review threads. */
export function WorkPart({
	detail,
	anchor,
	threadId,
}: {
	detail: GitHubDetail;
	anchor: string;
	threadId?: string;
}) {
	const { notes, unplaced } = useThreads(detail, undefined, threadId);
	const part = filePart(anchor, detail.changes);
	if (!part) {
		return null;
	}
	const { file, line, side } = part;
	const at = line ? file.lines.indexOf(line) : -1;
	const number = side === "OLD" ? line?.oldLine : line?.newLine;
	const { additions, deletions } = file;
	return (
		<div className={cn(s.base, s.stack)}>
			<GitHubDiff
				diff={{
					location: file.path,
					url: file.url,
					text: "",
					notes,
					lines: line ? file.lines.slice(Math.max(0, at - 3), at + 4) : file.lines,
					linkSide: /^(?:deleted|removed)$/iu.test(file.status) ? "OLD" : "NEW",
					changes: additions != null && deletions != null ? { additions, deletions } : undefined,
					selection:
						side && number !== undefined ? { side, startLine: number, endLine: number } : undefined,
				}}
			/>
			{line && hasText(threadId) && unplaced}
		</div>
	);
}
