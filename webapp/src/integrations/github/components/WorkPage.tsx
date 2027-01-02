import {
	ChecklistIcon,
	CommentDiscussionIcon,
	FileDiffIcon,
	GitCommitIcon,
	MilestoneIcon,
	RepoIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { useState } from "react";
import { flushSync } from "react-dom";
import type { GitHubDetail, ProviderReference, UserInfo, WorkChanges } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { CopyButton } from "@/components/ui/copy-button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { displayHost } from "@/domain/integrations/tools";
import { ArrivalTarget } from "@/domain/items/ArrivalTarget";
import { filePart } from "@/domain/items/file-part";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { reviewThreads, useReviewLines } from "@/domain/items/review-threads";
import { ReviewLines, type LineNotes } from "@/domain/items/scm-conversation";
import { isAvailableReference, isRemovedReference } from "@/domain/navigation/reference-visibility";
import { adapter } from "@/integrations/github/artwork";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import { GitHubReviewers } from "@/integrations/github/items/pull-request/MergeBox";
import { GitHubFiles, type GitHubFile } from "@/integrations/github/items/repository/Repository";
import { formatCalendarDate } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { GitHubComment } from "./Comment";
import { Counter } from "./Counter";
import { GitHubDiff, GitHubDiffStat, GitHubReviewThread } from "./Diff";
import { GitHubAvatars, GitHubIdentity, type GitHubActor } from "./Identity";
import { GitHubBranch, GitHubReference } from "./Reference";
import { RepositoryLabel } from "./RepositoryLabel";
import { State } from "./State";
import { decisions, merge as mergeStates, pulls, unseen } from "./states";
import { Timestamp } from "./Timestamp";
import { accountOf, sidebarParts } from "./work-sidebar";
import { CommitsPanel } from "./WorkCommits";
import layout from "@/domain/items/item-page.module.css";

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

function useThreads(detail: GitHubDetail, onNavigate?: () => void) {
	const now = new Date(useNow());
	const changes = detail.work.type === "PULL_REQUEST" ? detail.changes : undefined;
	const { findings, context } = useReviewLines(changes, undefined, () => null, onNavigate);
	const threads = reviewThreads(
		detail,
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

function Account({ user }: { user: UserInfo | undefined }) {
	const known = accountOf(user);
	return (
		known && (
			<ProviderLink href={known.href}>
				<bdi className={s.at}>{known.actor.login}</bdi>
			</ProviderLink>
		)
	);
}

/** The state from the page's own read of the work. Without that read, the state of the reference. */
function stateCode({ work }: GitHubDetail, reference: ProviderReference) {
	if (isAvailableReference(work.reference)) {
		return work.state;
	}
	return isAvailableReference(reference) ? reference.state?.code : undefined;
}

/** Who closed the work and when, as far as the tool reported it. */
function Closing({ detail, now }: Pick<Shown, "detail" | "now">) {
	const { closedAt, closedBy } = detail;
	const named = accountOf(closedBy) !== undefined;
	if (!named && !closedAt) {
		return null;
	}
	return (
		<span className={cn(s.line, s.muted)}>
			{named && <Account user={closedBy} />}
			{named ? "closed this" : "Closed"}
			{closedAt && <Timestamp at={closedAt} asOf={now} />}
		</span>
	);
}

/** GitHub words it by state. Without the person who merged, the author keeps the verb. */
function StateLine({ detail, reference, now }: Shown) {
	const { work, sourceBranch, targetBranch, merge, commits } = detail;
	const code = stateCode(detail, reference);
	const mergedBy = code === "MERGED" ? accountOf(merge?.mergedBy) : undefined;
	const person = mergedBy ? merge?.mergedBy : work.author;
	const who = accountOf(person) !== undefined && <Account user={person} />;
	const closing = code === "CLOSED" && <Closing detail={detail} now={now} />;
	if (work.type !== "PULL_REQUEST") {
		return (
			<>
				{who !== false && (
					<span className={cn(s.line, s.muted)}>
						{who} opened this issue
						{work.createdAt && <Timestamp at={work.createdAt} asOf={now} />}
					</span>
				)}
				{closing}
			</>
		);
	}
	let verb = code === "CLOSED" ? "wanted to merge" : "wants to merge";
	if (code === "MERGED") {
		verb = mergedBy ? "merged" : "opened this pull request, which was merged";
	}
	const total = commits?.total;
	if (total !== undefined && total > 0 && (code !== "MERGED" || mergedBy)) {
		verb += ` ${formatNumber(total)} ${total === 1 ? "commit" : "commits"}`;
	}
	const hasSource = hasText(sourceBranch);
	const hasTarget = hasText(targetBranch);
	const branches = hasSource || hasTarget;
	const alone = mergedBy ? " merged this pull request" : " opened this pull request";
	const mergedAt = code === "MERGED" ? merge?.mergedAt : undefined;
	const sha = code === "MERGED" ? merge?.mergeCommitSha : undefined;
	return (
		<>
			{(who !== false || branches) && (
				<span className={cn(s.line, s.muted)}>
					{who}
					{who !== false && (branches ? ` ${verb} ` : alone)}
					{branches && (
						<span className={p.branches}>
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
					)}
					{mergedAt && <Timestamp at={mergedAt} asOf={now} />}
				</span>
			)}
			{hasText(sha) && (
				<span className={cn(s.line, s.muted)}>
					Merge commit
					<ProviderLink href={merge?.mergeCommitUrl}>
						<GitHubReference place={{ kind: "commit", sha: sha.slice(0, 7) }} />
					</ProviderLink>
					<CopyButton value={sha} aria-label="Copy merge commit hash" />
				</span>
			)}
			{closing}
		</>
	);
}

function Header({
	detail,
	reference,
	now,
	level,
	open,
}: Shown & Pick<WorkPageProps, "level" | "open">) {
	const { work } = detail;
	const Title = level === 2 ? "h1" : "h2";
	const { place, origin, state: stored } = reference;
	const host = displayHost(origin.provider, origin.host);
	const repository = isAvailableReference(place)
		? firstNonBlank(place.nativeLabel, place.title)
		: undefined;
	const kind = work.type === "PULL_REQUEST" ? "github.pull_request" : "github.issue";
	const code = stateCode(detail, reference);
	const draft = work.type === "PULL_REQUEST" && work.isDraft === true && code === "OPEN";
	const state = draft
		? pulls.DRAFT
		: ((code === undefined ? undefined : adapter.state(kind, code)) ??
			(stored && { ...unseen, label: stored.name }));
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
				{open && <span className={cn(s.end, s.line)}>{open}</span>}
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
	const assignees = side?.assignees ?? [];
	const labels = side?.labels ?? [];
	const milestone = side?.milestone;
	if (
		reviewers.length === 0 &&
		assignees.length === 0 &&
		labels.length === 0 &&
		!milestone &&
		participants.length === 0 &&
		!links
	) {
		return null;
	}
	return (
		<aside
			aria-label={detail.work.type === "PULL_REQUEST" ? "Pull request details" : "Issue details"}
			className={cn(c.sidebar, s.stack)}
		>
			{reviewers.length > 0 && <GitHubReviewers people={reviewers} level={level} />}
			{assignees.length > 0 && (
				<div className={s.stack}>
					<Heading className={r.title}>Assignees</Heading>
					{assignees.map(({ actor, href }) => (
						<div key={actor.login}>
							<ProviderLink href={href}>
								<GitHubIdentity actor={actor} />
							</ProviderLink>
						</div>
					))}
				</div>
			)}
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
			{milestone && (
				<div className={s.stack}>
					<Heading className={r.title}>Milestone</Heading>
					<div className={s.line}>
						<MilestoneIcon aria-hidden />
						<ProviderLink href={milestone.url}>
							<bdi className={s.at}>{milestone.title}</bdi>
						</ProviderLink>
						{milestone.state === "CLOSED" && <span>Closed</span>}
						{milestone.state !== "CLOSED" && milestone.dueOn && (
							<span>Due by {formatCalendarDate(milestone.dueOn)}</span>
						)}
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
		</aside>
	);
}

/** What GitHub reports about the merge. A state that says nothing to act on stays out. */
function mergeState({ mergeable, mergeStateStatus }: NonNullable<GitHubDetail["merge"]>) {
	if (mergeable === false || mergeStateStatus === "DIRTY") {
		return mergeStates.DIRTY;
	}
	if (mergeStateStatus === "BLOCKED" || mergeStateStatus === "BEHIND") {
		return mergeStates[mergeStateStatus];
	}
	return mergeable === true || mergeStateStatus === "CLEAN" ? mergeStates.CLEAN : undefined;
}

/** Review decision, checks and merge state, as GitHub ends the timeline of an open pull request. */
function MergeBox({ detail, reference }: Pick<WorkPageProps, "detail" | "reference">) {
	const { type, checks, reviewDecision } = detail.work;
	if (type !== "PULL_REQUEST" || stateCode(detail, reference) !== "OPEN") {
		return null;
	}
	const overall = checks && adapter.state("scm.check_rollup", checks);
	const merging = detail.merge && mergeState(detail.merge);
	if (!reviewDecision && !overall && !merging) {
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
			{merging && (
				<div className={s.stack}>
					<State state={merging} />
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
					<GitHubFilesChanged files={changes.files} notes={notes} partLink={partLink} />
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
	const commits =
		work.type === "PULL_REQUEST" && isAvailableReference(work.reference)
			? detail.commits
			: undefined;
	const Heading = `h${level}` as const;
	const aside = <Aside detail={detail} level={level} links={links} />;
	const conversation = (
		<div className={layout.columns}>
			<div className={layout.review}>
				<ReviewLines value={context}>{review}</ReviewLines>
			</div>
			<div className={cn(layout.content, s.stack, c.conversation)}>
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
			<Header detail={detail} reference={reference} now={now} level={level} open={open} />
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
							{commits && commits.commits.length > 0 && (
								<TabsTrigger value="commits">
									<GitCommitIcon aria-hidden />
									Commits
									{commits.total !== undefined && <Counter count={commits.total} />}
								</TabsTrigger>
							)}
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
					{commits && commits.commits.length > 0 && (
						<TabsContent value="commits" keepMounted className={s.stack}>
							<CommitsPanel commits={commits} now={now} />
						</TabsContent>
					)}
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
	review,
}: {
	detail: GitHubDetail;
	anchor: string;
	review?: ItemParts["review"];
}) {
	const { notes, context } = useThreads(detail);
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
			{context && review && (
				<div hidden>
					<ReviewLines value={{ ...context, focus: line && { line, side } }}>{review}</ReviewLines>
				</div>
			)}
		</div>
	);
}
