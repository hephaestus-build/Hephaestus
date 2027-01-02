import { cn } from "cn";
import { Fragment, useId, useState, type ReactNode } from "react";
import type {
	EvidenceLine,
	GitLabDetail,
	UserInfo,
	WorkChanges,
	WorkReviewThread,
} from "@/api/types.gen";
import { CopyButton } from "@/components/ui/copy-button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { AccountRef } from "@/domain/items/AccountRef";
import { ArrivalTarget } from "@/domain/items/ArrivalTarget";
import { filePart } from "@/domain/items/file-part";
import type { Visible } from "@/domain/items/item-reference";
import { placeName } from "@/domain/items/ladder";
import { ProviderLink } from "@/domain/items/ProviderLink";
import {
	commentLine,
	ReviewLines,
	type LineFinding,
	type LineNotes,
} from "@/domain/items/scm-conversation";
import { isAvailableReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { adapter, suppliedState } from "@/integrations/gitlab/artwork";
import { Milestone } from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { GitLabReviewers } from "@/integrations/gitlab/items/pull-request/GitLabReviewers";
import { formatCalendarDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { capitalise, firstNonBlank, hasText } from "@/lib/text";
import { userActor } from "./actor";
import { GitLabAlert } from "./Alert";
import { Badge } from "./Badge";
import { CommitRef } from "./CommitRef";
import { Counter } from "./Counter";
import { GitLabAvatar } from "./Identity";
import { Label as GitLabLabel } from "./Label";
import { Mark } from "./Mark";
import { Person } from "./Person";
import { GitLabReference } from "./Reference";
import { State } from "./State";
import { mergeRequest } from "./states";
import { Age } from "./Timestamp";
import { sidebarParts } from "./work-sidebar";
import { Markdown, Thread, ThreadNotes } from "./WorkActivity";
import { ChangedFile, ChangesPanel } from "./WorkChanges";
import { CommitsPanel } from "./WorkCommits";
import { hasPipeline, PipelinePanel, PipelineWidget } from "./WorkPipeline";
import page from "./WorkPage.module.css";
import layout from "@/domain/items/item-page.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface WorkPageProps extends ItemParts {
	detail: GitLabDetail;
}

type View = "overview" | "commits" | "pipelines" | "changes";

function nativeState({ work }: GitLabDetail, reference: ItemParts["reference"]) {
	if (!isAvailableReference(work.reference)) {
		return suppliedState(reference);
	}
	if (work.type === "PULL_REQUEST") {
		return work.isDraft === true && work.state === "OPEN"
			? mergeRequest.DRAFT
			: mergeRequest[work.state];
	}
	return adapter.state(reference.kind, work.state) ?? suppliedState(reference);
}

function Branch({ name }: { name: string }) {
	return <GitLabReference value={{ kind: "branch", name }} register="native" />;
}

/** GitLab's own sentence under the title: who asked to merge which branch, or who created the item. */
function Byline({ detail, noun }: { detail: GitLabDetail; noun: string }) {
	const { work, sourceBranch, targetBranch } = detail;
	const author =
		work.author && isAvailableReference(work.author.reference) ? (
			<Person user={work.author} />
		) : undefined;
	const created = work.createdAt && (
		<span className={css.subtle}>
			<Age at={work.createdAt} />
		</span>
	);
	if (work.type === "PULL_REQUEST" && hasText(targetBranch)) {
		return (
			<>
				{author}
				<span>{author ? "requested to merge" : "Requested to merge"}</span>
				{hasText(sourceBranch) && (
					<span className={css.pair}>
						<Branch name={sourceBranch} />
						<CopyButton value={sourceBranch} aria-label="Copy source branch" />
					</span>
				)}
				<span>into</span>
				<Branch name={targetBranch} />
				{created}
			</>
		);
	}
	if (!author && !created) {
		return null;
	}
	return (
		<>
			<span>{capitalise(noun)} created</span>
			{created}
			{author && (
				<>
					<span>by</span>
					{author}
				</>
			)}
		</>
	);
}

function Header({ detail, parts }: { detail: GitLabDetail; parts: ItemParts }) {
	const { reference, level, revision, open } = parts;
	const { work } = detail;
	const available = isAvailableReference(work.reference);
	const Title = level === 2 ? "h1" : "h2";
	const status = nativeState(detail, reference);
	const place = placeName(reference);
	const placeUrl = isVisibleReference(reference.place) ? reference.place.url : undefined;
	const groups = hasText(place) ? place.split("/") : [];
	const project = groups.pop();
	const number = reference.nativeLabel;
	const commit =
		reference.kind === "gitlab.merge_request" &&
		revision !== undefined &&
		/^[a-f0-9]{7,64}$/iu.test(revision);
	const updated =
		available && work.updatedAt && work.updatedAt.getTime() !== work.createdAt?.getTime()
			? work.updatedAt
			: undefined;
	return (
		<header className={page.header}>
			<div className={page.crumbRow}>
				<ol className={page.crumbs} aria-label={`Location in ${reference.origin.name}`}>
					{groups.map((group, index) => (
						<li key={index}>
							{index === 0 && <Mark size={16} />}
							<bdi>{group}</bdi>
						</li>
					))}
					{project !== undefined && (
						<li>
							{groups.length === 0 && <Mark size={16} />}
							<ProviderLink href={placeUrl}>
								<bdi>{project}</bdi>
							</ProviderLink>
						</li>
					)}
					<li>
						{project === undefined && <Mark size={16} />}
						{capitalise(reference.noun.many)}
					</li>
					{hasText(number) && (
						<li>
							<bdi dir="ltr">{number}</bdi>
						</li>
					)}
				</ol>
				{open && <div className={cn(css.row, css.subtle)}>{open}</div>}
			</div>
			<Title className={page.title} data-density={parts.density}>
				<bdi dir="auto">
					{firstNonBlank(reference.title, number) ?? capitalise(reference.noun.one)}
				</bdi>
			</Title>
			<div className={cn(css.row, page.byline)}>
				{status && <Badge value={status} register="native" textOnly />}
				{available && <Byline detail={detail} noun={reference.noun.one} />}
				{updated && (
					<span className={css.subtle}>
						Updated <Age at={updated} />
					</span>
				)}
				{commit && (
					<span className={cn(css.pair, css.subtle)}>
						Commit <code className={css.code}>{revision.slice(0, 8)}</code>
						<CopyButton value={revision} aria-label="Copy commit hash" />
					</span>
				)}
			</div>
		</header>
	);
}

/** The name of an account in the side column, with its profile or, without an address, its details. */
function AccountName({ user }: { user: UserInfo & { reference: Visible } }) {
	const { actor, url } = userActor(user);
	return url === undefined ? (
		<AccountRef provider={user.reference.origin.provider} name={actor.name} login={actor.handle} />
	) : (
		<ProviderLink href={url}>{actor.name}</ProviderLink>
	);
}

/** Assignees, reviewers, labels, milestone and linked work, in the order of GitLab's side column. */
function Side({ detail, parts }: { detail: GitLabDetail; parts: ItemParts }) {
	const { assignees, reviewers, labels, milestone } = sidebarParts(detail);
	const { level, links, reference } = parts;
	if (
		assignees.length === 0 &&
		reviewers.length === 0 &&
		labels.length === 0 &&
		!milestone &&
		!links
	) {
		return null;
	}
	const Title = `h${level}` as const;
	return (
		<aside aria-label={`${capitalise(reference.noun.one)} details`} className={page.side}>
			{assignees.length > 0 && (
				<div className={css.reviewers}>
					<Title className={css.strong}>
						{assignees.length === 1 ? "Assignee" : `${formatNumber(assignees.length)} Assignees`}
					</Title>
					{assignees.map((user) => (
						<div key={user.id} className={css.reviewer}>
							<GitLabAvatar actor={userActor(user).actor} />
							<bdi className={css.grow}>
								<AccountName user={user} />
							</bdi>
						</div>
					))}
				</div>
			)}
			{reviewers.length > 0 && (
				<GitLabReviewers
					register="native"
					level={level}
					reviewers={reviewers.map(({ verdict, ...user }) => ({
						actor: userActor(user).actor,
						verdict,
						label: <AccountName user={user} />,
					}))}
				/>
			)}
			{labels.length > 0 && (
				<div className={css.stack}>
					<Title className={css.strong}>Labels</Title>
					<div className={css.row}>
						{labels.map(({ id, ...label }) => (
							<GitLabLabel key={id} label={label} register="native" />
						))}
					</div>
				</div>
			)}
			{milestone && (
				<div className={css.stack}>
					<Title className={css.strong}>Milestone</Title>
					<div className={css.row}>
						<Milestone />
						<ProviderLink href={milestone.url}>
							<bdi>{milestone.title}</bdi>
						</ProviderLink>
						{milestone.state === "CLOSED" && <span className={css.subtle}>Closed</span>}
						{milestone.state !== "CLOSED" && milestone.dueOn && (
							<span className={css.subtle}>Due {formatCalendarDate(milestone.dueOn)}</span>
						)}
					</div>
				</div>
			)}
			{links && <div>{links}</div>}
		</aside>
	);
}

/** Who merged or closed the work and when, as far as the tool reported it. */
function Outcome({ detail, reference }: { detail: GitLabDetail } & Pick<ItemParts, "reference">) {
	const { work, merge, targetBranch } = detail;
	if (work.state === "OPEN") {
		return null;
	}
	const merged = work.state === "MERGED";
	const state = nativeState(detail, reference);
	const by = merged ? merge?.mergeUser : detail.closedBy;
	const at = merged ? merge?.mergedAt : detail.closedAt;
	const person = by && isAvailableReference(by.reference) ? by : undefined;
	const sha = merged ? merge?.mergeCommitSha : undefined;
	if (!person && !at && !hasText(sha)) {
		return null;
	}
	return (
		<div className={cn(css.panel, page.widget)}>
			<div className={cn(css.inset, page.widgetRow)}>
				{state && <State value={state} decorative size={glSize.large} />}
				<div className={cn(css.grow, css.stack)}>
					<div className={css.row}>
						<b>
							{merged ? "Merged" : "Closed"}
							{person && " by"}
						</b>
						{person && <Person user={person} />}
						{at && (
							<span className={css.subtle}>
								<Age at={at} />
							</span>
						)}
					</div>
					{hasText(sha) && (
						<div className={cn(css.row, css.subtle)}>
							Changes merged
							{hasText(targetBranch) && (
								<>
									{" "}
									into <Branch name={targetBranch} />
								</>
							)}{" "}
							with{" "}
							<CommitRef sha={sha} url={merge?.mergeCommitUrl} label="Copy merge commit hash" />
						</div>
					)}
				</div>
			</div>
		</div>
	);
}

function Approval({ detail }: { detail: GitLabDetail }) {
	const { reviewDecision, reviewers = [] } = detail.work;
	const decision = reviewDecision && adapter.state("scm.review_decision", reviewDecision);
	if (!decision) {
		return null;
	}
	const approvers = reviewers.flatMap(({ state, user }) =>
		state === "APPROVED" && isAvailableReference(user.reference)
			? [userActor({ ...user, reference: user.reference }).actor]
			: [],
	);
	return (
		<div className={cn(css.panel, page.widget)}>
			<div className={cn(css.inset, page.widgetRow)}>
				<Badge value={decision} register="native" />
				{approvers.length > 0 && (
					<span className={css.row}>
						Approved by
						{approvers.map((actor) => (
							<span key={actor.id} className={css.pair}>
								<GitLabAvatar actor={actor} />
								<bdi>{actor.name}</bdi>
							</span>
						))}
					</span>
				)}
			</div>
		</div>
	);
}

function useLineNotes(changes: WorkChanges | undefined, onNavigate?: () => void) {
	const [findings, setFindings] = useState<LineFinding[]>([]);
	const context = changes ? { changes, setFindings, onNavigate } : null;
	return { findings, context };
}

function lineNotes(
	changes: WorkChanges | undefined,
	threads: readonly WorkReviewThread[],
	findings: readonly LineFinding[],
	level: 2 | 3,
	threadId: (index: number) => string,
) {
	const notes = new Map<EvidenceLine, ReactNode[]>();
	const placed = new Set<number>();
	const add = (line: EvidenceLine, note: ReactNode) => {
		notes.set(line, [...(notes.get(line) ?? []), note]);
	};
	for (const { id, line, note } of findings) {
		add(line, <Fragment key={id}>{note}</Fragment>);
	}
	for (const [index, thread] of threads.entries()) {
		const line = thread.comments.length > 0 ? commentLine(changes, thread) : undefined;
		if (line) {
			placed.add(index);
			add(line, <ThreadNotes key={thread.id} thread={thread} level={level} id={threadId(index)} />);
		}
	}
	return { notes: notes satisfies LineNotes, placed };
}

/** A GitLab merge request or issue in GitLab's own order: header, tabs, description, widgets, activity. */
export function WorkPage({ detail, ...parts }: WorkPageProps) {
	const { level, review, history, reference } = parts;
	const [view, setView] = useState<View>("overview");
	const uid = useId();
	const { work } = detail;
	const available = isAvailableReference(work.reference);
	const request = available && work.type === "PULL_REQUEST";
	const changes = request ? detail.changes : undefined;
	const threads = available ? detail.discussions.threads : [];
	const { findings, context } = useLineNotes(changes, () => setView("changes"));
	const threadId = (index: number) => `${uid}-thread-${index}`;
	const { notes, placed } = lineNotes(changes, threads, findings, level, threadId);
	const Title = `h${level}` as const;
	const pipelines = request && hasPipeline(detail);
	const comments = threads.reduce((sum, thread) => sum + thread.comments.length, 0);
	const partial = available && detail.discussions.partial;
	const commits = request && detail.commits?.commits[0] ? detail.commits : undefined;
	const tabs = pipelines || changes !== undefined || commits !== undefined;
	const showJobs = pipelines ? () => setView("pipelines") : undefined;

	const overview = (
		<div className={page.blocks}>
			{available && hasText(detail.body) && (
				<section className={page.block} aria-label="Description">
					<Title className="sr-only">Description</Title>
					<ArrivalTarget part="DESCRIPTION" id="description">
						<Markdown text={detail.body} level={level} />
					</ArrivalTarget>
				</section>
			)}
			{request && (
				<>
					<PipelineWidget detail={detail} onOpen={showJobs} />
					<Approval detail={detail} />
				</>
			)}
			{available && <Outcome detail={detail} reference={reference} />}

			{(comments > 0 || partial) && (
				<section className={cn(css.stack, page.block)} aria-label="Activity">
					<Title className={page.sectionTitle}>Activity</Title>
					{partial && <GitLabAlert variant="info" text="Only some comments are available." />}
					{comments > 0 && (
						<ul className={page.blocks}>
							{threads.map((thread, index) => (
								<Thread
									key={thread.id}
									thread={thread}
									level={level}
									inDiff={
										placed.has(index)
											? {
													href: `#${threadId(index)}`,
													onOpen: () => setView("changes"),
												}
											: undefined
									}
								/>
							))}
						</ul>
					)}
				</section>
			)}
			{history && (
				<section className={cn(css.stack, page.block)} aria-label="History">
					<Title className={page.sectionTitle}>History</Title>
					{history}
				</section>
			)}
		</div>
	);
	const finding = (
		<div className={layout.review} hidden={tabs && view !== "overview"}>
			<ReviewLines value={context}>{review}</ReviewLines>
		</div>
	);
	const side = <Side detail={detail} parts={parts} />;
	const noun = capitalise(reference.noun.one);
	return (
		<article className={cn(css.base, page.page)}>
			<Header detail={detail} parts={parts} />
			{tabs ? (
				<Tabs
					value={view}
					onValueChange={(value) => {
						if (value) {
							setView(value);
						}
					}}
				>
					<TabsList variant="line" aria-label={`${noun} sections`} className={page.tabs}>
						<TabsTrigger value="overview" className={page.tab}>
							Overview
							{comments > 0 && !partial && <Counter count={comments} />}
						</TabsTrigger>
						{commits && (
							<TabsTrigger value="commits" className={page.tab}>
								Commits
								{commits.total !== undefined && <Counter count={commits.total} />}
							</TabsTrigger>
						)}
						{pipelines && (
							<TabsTrigger value="pipelines" className={page.tab}>
								Pipelines
							</TabsTrigger>
						)}
						{changes && (
							<TabsTrigger value="changes" className={page.tab}>
								Changes
								{detail.changedFiles !== undefined && <Counter count={detail.changedFiles} />}
							</TabsTrigger>
						)}
					</TabsList>
					<div className={cn(layout.columns, page.body)}>
						{finding}
						<div className={cn(layout.content, page.main)}>
							<TabsContent value="overview" keepMounted className={page.panel}>
								{overview}
							</TabsContent>
							{commits && (
								<TabsContent value="commits" keepMounted className={page.panel}>
									<CommitsPanel commits={commits} level={level} />
								</TabsContent>
							)}
							{pipelines && (
								<TabsContent value="pipelines" keepMounted className={page.panel}>
									<PipelinePanel detail={detail} level={level} />
								</TabsContent>
							)}
							{changes && (
								<TabsContent value="changes" keepMounted className={page.panel}>
									<ChangesPanel
										detail={detail}
										changes={changes}
										notes={notes}
										level={level}
										uid={uid}
										partLink={parts.partLink}
									/>
								</TabsContent>
							)}
						</div>
						{side}
					</div>
				</Tabs>
			) : (
				<div className={cn(layout.columns, page.body)}>
					{finding}
					<div className={cn(layout.content, page.main)}>{overview}</div>
					{side}
				</div>
			)}
		</article>
	);
}

/** Lines of context on each side of the line that a part names. */
const CONTEXT_LINES = 8;

/** One changed file, or one line in it with the lines around it. */
export function WorkPart({ detail, anchor, ...parts }: WorkPageProps & { anchor: string }) {
	const { level, review } = parts;
	const uid = useId();
	const { work } = detail;
	const match =
		isAvailableReference(work.reference) && work.type === "PULL_REQUEST"
			? filePart(anchor, detail.changes)
			: undefined;
	const changes = match && detail.changes ? { ...detail.changes, files: [match.file] } : undefined;
	const { findings, context } = useLineNotes(changes);
	if (!match || !changes) {
		return null;
	}
	const { file, line, side } = match;
	const { notes } = lineNotes(
		changes,
		detail.discussions.threads,
		findings,
		level,
		(index) => `${uid}-thread-${index}`,
	);
	const at = line ? file.lines.indexOf(line) : -1;
	const number = side === "OLD" ? line?.oldLine : line?.newLine;
	return (
		<div className={cn(css.base, page.page)}>
			<ChangedFile
				file={file}
				notes={notes}
				lines={
					at < 0
						? file.lines
						: file.lines.slice(Math.max(0, at - CONTEXT_LINES), at + CONTEXT_LINES + 1)
				}
				selection={
					side !== undefined && number !== undefined
						? { side, startLine: number, endLine: number }
						: undefined
				}
			/>
			{/* A finding registers its note on a line only while its review is mounted. */}
			<div hidden>
				<ReviewLines value={context && { ...context, focus: line && { line, side } }}>
					{review}
				</ReviewLines>
			</div>
		</div>
	);
}
