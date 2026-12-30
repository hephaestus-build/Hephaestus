import { Fragment, useState, type ReactElement, type ReactNode } from "react";
import type {
	WorkDiscussions,
	WorkReply,
	EvidenceLine,
	UserInfo,
	VisibleReference,
	WorkChanges,
	WorkFile,
	WorkItem,
	WorkReviewThread,
} from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { Section } from "@/components/patterns/page/Section";
import { useNow } from "@/hooks/use-now";
import { asDate, formatDayTime, formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { capitalise, hasText } from "@/lib/text";
import { ArrivalTarget } from "./ArrivalTarget";
import { ProviderLink } from "./ProviderLink";
import { commentLine, ReviewLines, type LineFinding, type LineNotes } from "./scm-conversation";

export interface ScmDetail {
	work: WorkItem;
	body?: string;
	sourceBranch?: string;
	targetBranch?: string;
	changes?: WorkChanges;
	discussions?: WorkDiscussions;
	headSha?: string;
	commitUrl?: string;
}

interface ScmContentProps {
	detail: ScmDetail;
	level: 2 | 3;
	renderAuthor: (
		author: Pick<UserInfo, "id" | "login"> & Pick<VisibleReference, "title" | "avatarUrl" | "url">,
	) => ReactElement;
	renderBranch: (name: string) => ReactElement;
	renderComment?: (comment: WorkReply) => ReactElement;
	renderDescription?: (body: ReactElement) => ReactElement;
	renderFiles?: (files: WorkChanges["files"], notes: LineNotes) => ReactNode;
	renderDiff?: (diff: {
		text: string;
		lines: WorkFile["lines"];
		notes: LineNotes;
		linkSide: "OLD" | "NEW";
	}) => ReactNode;
	renderDiffStat?: (file: WorkFile) => ReactNode;
	checks?: ReactElement;
	review?: ReactElement;
	children?: ReactNode;
	afterSummary?: ReactNode;
	onNavigate?: () => void;
}

export function ScmContent({
	detail,
	level,
	renderAuthor,
	renderBranch,
	renderComment,
	renderDescription,
	renderFiles,
	renderDiff,
	renderDiffStat,
	checks,
	review,
	children,
	afterSummary,
	onNavigate,
}: ScmContentProps) {
	const today = new Date(useNow());
	const { work, body } = detail;
	const changes = work.type === "PULL_REQUEST" ? detail.changes : undefined;
	const { findings, context } = useReviewLines(changes, renderDiff, renderFiles, onNavigate);
	if (!isAvailableReference(work.reference)) {
		return null;
	}
	const byline = authorByline(detail, renderAuthor);
	const created = asDate(work.createdAt);
	const updated = asDate(work.updatedAt);
	const { source, target } = branches(detail, renderBranch);
	const { notes, discussion } = reviewDiscussions(detail, level, renderComment, findings);
	const hasBody = hasText(body) && body.trim() !== "";
	const hasAuthorOrDates = byline !== undefined || created !== undefined || updated !== undefined;
	const hasBranches = source !== undefined || target !== undefined;
	const hasSummary =
		hasAuthorOrDates || hasBranches || checks != null || review != null || children != null;
	if (!hasSummary && afterSummary == null && !changes && !hasBody && !discussion) {
		return null;
	}
	return (
		<div data-agent-hidden className="grid min-w-0 gap-6 text-sm wrap-anywhere">
			{hasSummary && (
				<div className="grid min-w-0 gap-3">
					{hasAuthorOrDates && (
						<div className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground">
							{byline && (
								<span className="inline-flex min-w-0 items-center gap-1">
									<span className="sr-only">Author</span>
									{byline}
								</span>
							)}
							{created && (
								<span>
									Opened{" "}
									<time title={formatDateTime(created)} dateTime={created.toISOString()}>
										{formatDayTime(created, today)}
									</time>
								</span>
							)}
							{updated && updated.getTime() !== created?.getTime() && (
								<span>
									Updated{" "}
									<time title={formatDateTime(updated)} dateTime={updated.toISOString()}>
										{formatDayTime(updated, today)}
									</time>
								</span>
							)}
						</div>
					)}
					{hasBranches && (
						<div className="flex min-w-0 flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
							{source && (
								<>
									<span className={target ? "sr-only" : undefined}>Source branch</span>
									{source}
								</>
							)}
							{source && target && <span aria-hidden>→</span>}
							{target && (
								<>
									<span className={source ? "sr-only" : undefined}>Target branch</span>
									{target}
								</>
							)}
						</div>
					)}
					{(checks ?? review) && (
						<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
							{checks}
							{review}
						</div>
					)}
					{children}
				</div>
			)}
			<ReviewLines value={context}>{afterSummary}</ReviewLines>
			{hasBody && (
				<Section title="Description" level={level} className="max-w-3xl">
					{description(body, level, renderDescription)}
				</Section>
			)}
			{discussion}
			{changes && (
				<FilesChanged
					changes={changes}
					notes={notes}
					level={level}
					detail={detail}
					renderFiles={renderFiles}
					renderDiff={renderDiff}
					renderDiffStat={renderDiffStat}
				/>
			)}
		</div>
	);
}

function description(body: string, level: 2 | 3, render: ScmContentProps["renderDescription"]) {
	const content = (
		<div className={UNTRUSTED_MARKDOWN_PROSE}>
			<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{body}</UntrustedMarkdown>
		</div>
	);
	return render ? render(content) : content;
}

/**
 * Puts each thread on its line of the shown changes, with the findings of the review.
 * A thread with no such line stays in `unplaced`, in the order that the tool reported.
 */
export function reviewThreads(
	detail: ScmDetail,
	findings: LineFinding[],
	renderThread: (thread: WorkReviewThread, line: EvidenceLine | undefined) => ReactElement,
) {
	const { work, changes } = detail;
	const notes = new Map<EvidenceLine, ReactNode[]>();
	for (const { id, line, note } of findings) {
		notes.set(line, [...(notes.get(line) ?? []), <Fragment key={id}>{note}</Fragment>]);
	}
	const unplaced: ReactElement[] = [];
	const { discussions } = detail;
	for (const thread of discussions?.threads ?? []) {
		if (thread.comments.length === 0) {
			continue;
		}
		const line = work.type === "PULL_REQUEST" ? commentLine(changes, thread) : undefined;
		const discussion = (
			<ArrivalTarget key={thread.id} part="COMMENT" id={thread.id}>
				{renderThread(thread, line)}
			</ArrivalTarget>
		);
		if (line) {
			notes.set(line, [...(notes.get(line) ?? []), discussion]);
		} else {
			unplaced.push(discussion);
		}
	}
	return { notes, unplaced, partial: discussions?.partial === true };
}

function reviewDiscussions(
	detail: ScmDetail,
	level: 2 | 3,
	renderComment: ScmContentProps["renderComment"],
	findings: LineFinding[],
) {
	const { notes, unplaced, partial } = reviewThreads(
		renderComment ? detail : { ...detail, discussions: undefined },
		findings,
		({ anchor, comments, resolved, outdated }, line) => (
			<div
				className="grid min-w-0 gap-2 rounded-lg border bg-card p-3 text-sm text-card-foreground"
				dir="auto"
			>
				<div className="flex flex-wrap gap-2 text-xs text-muted-foreground empty:hidden">
					{anchor && (
						<>
							{!line && (
								<code dir="ltr" className="wrap-anywhere">
									{anchor.path} · {anchor.sha.slice(0, 8)}
								</code>
							)}
							<span>
								{anchor.side === "LEFT" ? "Original" : "New"}{" "}
								{anchor.startLine !== undefined && anchor.startLine < anchor.line
									? `lines ${anchor.startLine}–${anchor.line}`
									: `line ${anchor.line}`}
							</span>
						</>
					)}
					{outdated === true && <span>Outdated</span>}
					{resolved !== undefined && <span>{resolved ? "Resolved" : "Unresolved"}</span>}
				</div>
				{comments.map((comment) => (
					<Fragment key={comment.id}>{renderComment?.(comment)}</Fragment>
				))}
			</div>
		),
	);
	const partialComments = partial || (!renderComment && detail.discussions?.partial === true);
	return {
		notes,
		discussion:
			unplaced.length > 0 || (partialComments && detail.work.type === "PULL_REQUEST") ? (
				<Section title="Discussion" level={level} className="max-w-3xl">
					{partialComments && (
						<p className="text-sm text-muted-foreground">Only some comments are available.</p>
					)}
					<div className="grid min-w-0 gap-4">{unplaced}</div>
				</Section>
			) : null,
	};
}

function FilesChanged({
	notes,
	changes,
	level,
	detail,
	renderFiles,
	renderDiff,
	renderDiffStat,
}: Pick<ScmContentProps, "level" | "detail" | "renderFiles" | "renderDiff" | "renderDiffStat"> & {
	changes: WorkChanges;
	notes: LineNotes;
}) {
	return (
		<Section level={level} title="Files changed" className="min-w-0">
			<div className="flex flex-wrap items-center gap-x-1.5 text-xs text-muted-foreground">
				<code title={changes.baseSha}>{changes.baseSha.slice(0, 8)}</code> to
				<ProviderLink href={changes.headSha === detail.headSha ? detail.commitUrl : undefined}>
					<code title={changes.headSha}>{changes.headSha.slice(0, 8)}</code>
				</ProviderLink>
			</div>
			{changes.partial && (
				<p className="text-sm text-muted-foreground">Only some changes are available.</p>
			)}
			{changes.files.length > 0 &&
				(renderFiles ? (
					renderFiles(changes.files, notes)
				) : (
					<ul className="grid min-w-0 gap-4">
						{changes.files.map((file) => (
							<li className="grid min-w-0 gap-1.5" key={file.path}>
								<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
									<ProviderLink href={file.url}>
										<code dir="ltr" className="text-xs wrap-anywhere">
											{file.path}
										</code>
									</ProviderLink>
									<span className="text-xs text-muted-foreground">
										{capitalise(file.status.toLowerCase())}
									</span>
									{renderDiffStat?.(file)}
								</div>
								{file.partial && (
									<p className="text-xs text-muted-foreground">Some lines are unavailable.</p>
								)}
								{file.lines.length > 0 &&
									renderDiff?.({
										text: "",
										lines: file.lines,
										notes,
										linkSide: /^(?:deleted|removed)$/iu.test(file.status) ? "OLD" : "NEW",
									})}
							</li>
						))}
					</ul>
				))}
		</Section>
	);
}

function authorByline(
	{ work: { author } }: ScmDetail,
	renderAuthor: ScmContentProps["renderAuthor"],
) {
	return author && isAvailableReference(author.reference)
		? renderAuthor({
				id: author.id,
				login: author.login,
				title: author.reference.title,
				avatarUrl: author.reference.avatarUrl,
				url: author.reference.url,
			})
		: undefined;
}
function branches(
	{ work, sourceBranch, targetBranch }: ScmDetail,
	renderBranch: ScmContentProps["renderBranch"],
) {
	if (work.type !== "PULL_REQUEST") {
		return {};
	}
	return {
		source: hasText(sourceBranch) ? renderBranch(sourceBranch) : undefined,
		target: hasText(targetBranch) ? renderBranch(targetBranch) : undefined,
	};
}

export function useReviewLines(
	changes: WorkChanges | undefined,
	renderDiff: ScmContentProps["renderDiff"],
	renderFiles: ScmContentProps["renderFiles"],
	onNavigate?: () => void,
) {
	const [findings, setFindings] = useState<LineFinding[]>([]);
	const displayedChanges = (renderDiff ?? renderFiles) && changes;
	const context = displayedChanges ? { changes: displayedChanges, setFindings, onNavigate } : null;

	return { findings, context };
}
