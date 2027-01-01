import {
	AlertIcon,
	ChevronRightIcon,
	InfoIcon,
	XCircleFillIcon,
	CheckIcon,
	FileCodeIcon,
	TerminalIcon,
} from "@primer/octicons-react";
import { cn } from "cn";
import { Fragment, type ReactElement, type ReactNode } from "react";
import type { EvidenceLine } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { diffLine, linkedGutter } from "@/integrations/citations/diff-line";
import type { Register, ItemLinks } from "@/integrations/define-integration";
import { pathWithBreaks } from "@/integrations/items/path-text";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import type { LineNotes } from "@/integrations/items/scm-conversation";
import { formatNumber } from "@/lib/numbers";
import { GitHubComment, type GitHubCommentData } from "./Comment";
import { Label as Badge } from "./Label";
import { State } from "./State";
import { conversation } from "./states";
import d from "./Code.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export interface GitHubDiffStatData {
	additions: number;
	deletions: number;
}
export function GitHubDiffStat({ changes }: { changes: GitHubDiffStatData }) {
	const { additions, deletions } = changes;
	const total = additions + deletions;
	const added = total <= 5 ? additions : Math.round((5 * additions) / total);
	const removed = total <= 5 ? deletions : 5 - added;
	function side(i: number) {
		if (i <= added) {
			return "add";
		}
		return i <= added + removed ? "del" : "unchanged";
	}
	return (
		<span className={cn(s.base, s.line, d.stat)} dir="ltr">
			<b className={cn(s.ink, s.green)}>+{formatNumber(additions)}</b>
			<b className={cn(s.ink, s.red)}>−{formatNumber(deletions)}</b>
			<span aria-hidden className={d.blocks}>
				{[1, 2, 3, 4, 5].map((i) => (
					<i key={i} data-side={side(i)} />
				))}
			</span>
		</span>
	);
}

function lineKind(line: string, inHunk: boolean) {
	if (!inHunk && /^(?:---|\+\+\+) /u.test(line)) {
		return "meta";
	}
	if (line.startsWith("+")) {
		return "add";
	}
	if (line.startsWith("-")) {
		return "del";
	}
	return line.startsWith(" ") ? "context" : "meta";
}

// An excerpt can start in the middle of a hunk. Only a hunk header establishes its coordinates.
function diffRows(text: string) {
	let left: number | undefined;
	let right: number | undefined;
	return text.split(/\r?\n/u).map((line, offset) => {
		const header = /^@@ -(?<old>\d{1,9})(?:,\d+)? \+(?<next>\d{1,9})(?:,\d+)? @@/u.exec(
			line,
		)?.groups;
		if (header) {
			left = Number(header.old);
			right = Number(header.next);
			return { line, offset, kind: "hunk" };
		}
		const kind = lineKind(line, left !== undefined);
		if (kind === "meta" && !line.startsWith("\\")) {
			left = undefined;
			right = undefined;
		}
		const old = kind === "add" || kind === "meta" ? undefined : left;
		const next = kind === "del" || kind === "meta" ? undefined : right;
		if (old !== undefined) {
			left = old + 1;
		}
		if (next !== undefined) {
			right = next + 1;
		}
		return { line, offset, kind, old, next };
	});
}

function CodeLine({
	line,
	other,
	startAt = 1,
}: {
	line: string;
	other?: string;
	startAt?: number;
}) {
	if (other === undefined) {
		return line;
	}
	let start = startAt;
	while (start < line.length && line[start] === other[start]) {
		start += 1;
	}
	// Keep a shared surrogate pair in one text node.
	if (start > startAt && /[\uD800-\uDBFF]$/u.test(line.slice(0, start))) {
		start -= 1;
	}
	let end = 0;
	while (
		end < Math.min(line.length, other.length) - start &&
		line.at(-1 - end) === other.at(-1 - end)
	) {
		end += 1;
	}
	if (end > 0 && /^[\uDC00-\uDFFF]/u.test(line.slice(-end))) {
		end -= 1;
	}
	const stop = line.length - end;
	return (
		<>
			{line.slice(0, start)}
			<mark>{line.slice(start, stop)}</mark>
			{line.slice(stop)}
		</>
	);
}

export interface GitHubThread {
	anchor: { side: "OLD" | "NEW"; line: number; startLine?: number };
	location: string;
	comments: readonly GitHubCommentData[];
	outdated?: boolean;
	resolution?: { resolved: false } | { resolved: true; by?: string };
	suggestion?: { before: string; after: string; applied?: boolean };
}

function SuggestedChange({
	before,
	after,
	applied,
	start,
	highlightWords = true,
}: {
	highlightWords?: boolean;
	before?: string;
	after: string;
	applied?: boolean;
	start?: number;
}) {
	const original = before?.split(/\r?\n/u) ?? [];
	const replacement = after.split(/\r?\n/u);
	return (
		<div className={cn(s.box, d.suggestion)}>
			<div className={cn(s.group, d.suggestionTitle)}>
				<small className={s.muted}>Suggested change</small>
				{applied === true && <Badge text="Applied" tone="secondary" />}
			</div>
			<div dir="ltr" className={d.diff}>
				{[original, replacement].map((lines, i) =>
					lines.map((text, index) => {
						const old = i === 0;
						const other = old ? replacement[index] : original[index];
						const sign = old ? "-" : "+";
						return (
							<div
								key={index}
								data-side={old ? "del" : "add"}
								className={cn(d.line, d.replacement)}
							>
								<LineNumber value={start === undefined ? undefined : start + index} />
								<span>{sign}</span>
								<code className={d.content}>
									{!highlightWords || other === undefined ? (
										<span>{text}</span>
									) : (
										<CodeLine line={text} other={other} startAt={0} />
									)}
								</code>
							</div>
						);
					}),
				)}
			</div>
		</div>
	);
}

export function GitHubReviewThread({
	thread,
	register = "native",
	inline = false,
}: {
	thread: GitHubThread;
	register?: Register;
	inline?: boolean;
}) {
	const { location, comments, outdated, resolution, suggestion, anchor } = thread;
	const resolved = resolution?.resolved === true;
	const heading = (
		<>
			{!inline && <code dir="ltr">{pathWithBreaks(location)}</code>}
			<small>
				{anchor.side === "OLD" ? "Original" : "New"}{" "}
				{anchor.startLine !== undefined && anchor.startLine !== anchor.line
					? `lines ${anchor.startLine}–${anchor.line}`
					: `line ${anchor.line}`}
			</small>
			{outdated === true && <State state={conversation.OUTDATED} register={register} />}
			{resolution && (
				<State
					state={resolved ? conversation.RESOLVED : conversation.UNRESOLVED}
					register={register}
				/>
			)}
			{resolved && resolution.by !== undefined && (
				<small>
					by <bdi>{resolution.by}</bdi>
				</small>
			)}
			{resolved && suggestion?.applied === true && <Badge text="Applied" tone="secondary" />}
		</>
	);
	const replies = comments.map((comment, i) => (
		<div className={cn(s.stack, d.reply)} key={i}>
			<GitHubComment thread comment={comment} register={register}>
				{i === 0 && suggestion && (
					<SuggestedChange
						before={suggestion.before}
						after={suggestion.after}
						applied={!resolved && suggestion.applied === true}
						start={anchor.startLine ?? anchor.line}
					/>
				)}
			</GitHubComment>
		</div>
	));
	return resolved ? (
		<details className={cn(s.base, s.box, d.resolved)}>
			<summary className={cn(s.head, s.group)}>
				<ChevronRightIcon />
				{heading}
			</summary>
			{replies}
		</details>
	) : (
		<div className={cn(s.base, s.box)}>
			<div className={cn(s.head, s.group)}>{heading}</div>
			{replies}
		</div>
	);
}

type LineReview = GitHubCommentData & { suggestion?: string };
function Review({
	review,
	start,
	original,
	register,
}: {
	original?: string;
	review: LineReview;
	start?: number;
	register?: Register;
}) {
	const { suggestion, body } = review;
	if (suggestion === undefined) {
		return (
			<div className={cn(s.base, s.box, d.reply)}>
				<GitHubComment thread comment={review} register={register} />
			</div>
		);
	}
	// Replace only the exact fenced text that the evidence reader separately identified.
	const fence = `\`\`\`suggestion\n${suggestion}\n\`\`\``;
	const text = body.replaceAll("\r\n", "\n");
	const index = text.indexOf(fence);
	const before = index === -1 ? body : text.slice(0, index);
	const after = index === -1 ? "" : text.slice(index + fence.length);
	return (
		<div className={cn(s.base, s.box, d.reply)}>
			<GitHubComment thread comment={{ ...review, body: after }} register={register}>
				{before !== "" && (
					<p className={d.prose} dir="auto">
						{before}
					</p>
				)}
				<SuggestedChange
					before={original}
					after={suggestion}
					start={start}
					highlightWords={false}
				/>
			</GitHubComment>
		</div>
	);
}

const annotationLevels = {
	FAILURE: { icon: XCircleFillIcon, ink: s.red, label: "Error" },
	WARNING: { icon: AlertIcon, ink: s.amber, label: "Warning" },
	NOTICE: { icon: InfoIcon, ink: s.blue, label: "Notice" },
};
export interface GitHubAnnotationData {
	level: keyof typeof annotationLevels;
	check: string;
	path?: string;
	line: number;
	message: string;
}
export function GitHubAnnotation({ annotation }: { annotation: GitHubAnnotationData }) {
	const { icon: Icon, ink, label } = annotationLevels[annotation.level];
	return (
		<div dir="auto" className={cn(s.base, s.stack, d.annotation)}>
			<div className={s.line}>
				<span className={cn(s.line, s.ink, ink)}>
					<Icon />
					<b>{label}</b>
				</span>
				<bdi>{annotation.check}</bdi>
				{annotation.path !== undefined && <code dir="ltr">{annotation.path}</code>}
				<span className={s.muted}>on line {annotation.line}</span>
			</div>
			<div dir="auto">{annotation.message}</div>
		</div>
	);
}

function LineNumber({
	side,
	value,
	selected,
	link,
}: {
	link?: string | ReactElement;
	value?: number;
	side?: "OLD" | "NEW";
	selected?: "OLD" | "NEW";
}) {
	return (
		<span className={d.number} data-selected={selected}>
			{link !== undefined && typeof link !== "string" ? (
				<InlineLink
					className="inline-flex min-h-6 min-w-6 items-center justify-end whitespace-nowrap"
					render={link}
					aria-label={
						value === undefined ? undefined : `${side === "OLD" ? "Original" : "New"} line ${value}`
					}
					tone="inherit"
				>
					{value}
				</InlineLink>
			) : (
				<ProviderLink className="justify-end whitespace-nowrap" href={link}>
					{value}
				</ProviderLink>
			)}
			{selected && (
				<span className="sr-only">
					{selected === "OLD" ? "Selected original line" : "Selected new line"}
				</span>
			)}
		</span>
	);
}

type DiffRow = ReturnType<typeof diffRows>[number];
interface Pair {
	before?: DiffRow;
	after?: DiffRow;
	full?: DiffRow;
}

// Pair runs within a single hunk. Never match through a context line or file boundary.
function pairs(rows: readonly DiffRow[]) {
	const result: Pair[] = [];
	let start = 0;
	while (start < rows.length) {
		const current = rows[start];
		if (!current) {
			break;
		}
		if (current.kind === "context") {
			result.push({ before: current, after: current });
			start += 1;
			continue;
		}
		if (current.kind !== "del" && current.kind !== "add") {
			result.push({ full: current });
			start += 1;
			continue;
		}
		const before: DiffRow[] = [];
		const after: DiffRow[] = [];
		while (rows[start]?.kind === "del") {
			const row = rows[start];
			if (row) {
				before.push(row);
			}
			start += 1;
		}
		while (rows[start]?.kind === "add") {
			const row = rows[start];
			if (row) {
				after.push(row);
			}
			start += 1;
		}
		for (let i = 0; i < Math.max(before.length, after.length); i += 1) {
			result.push({ before: before[i], after: after[i] });
		}
	}
	return result;
}
function selectedSide(row: DiffRow, selection: GitHubDiffData["selection"]) {
	if (!selection) {
		return;
	}
	const coordinate = selection.side === "OLD" ? row.old : row.next;
	return coordinate !== undefined &&
		coordinate >= selection.startLine &&
		coordinate <= selection.endLine
		? selection.side
		: undefined;
}
function Pane({
	link,
	row,
	other,
	selection,
	side,
}: {
	row?: DiffRow;
	link?: string | ReactElement;
	other?: DiffRow;
	selection: GitHubDiffData["selection"];
	side: "OLD" | "NEW";
}) {
	if (!row) {
		return <div aria-hidden className={d.absent} />;
	}
	const coordinate = side === "OLD" ? row.old : row.next;
	const selected = selectedSide(row, selection) === side ? side : undefined;
	return (
		<div className={cn(d.line, d.half)} data-side={row.kind} data-selected={selected}>
			<span className={d.paneName}>{side === "OLD" ? "Old" : "New"}</span>
			<LineNumber side={side} link={link} value={coordinate} selected={selected} />
			<code className={d.content}>
				<CodeLine line={row.line} other={row.kind === "context" ? undefined : other?.line} />
			</code>
		</div>
	);
}
function anchorRange(rows: readonly DiffRow[], side: "OLD" | "NEW", start: number, end: number) {
	if (!Number.isSafeInteger(start) || !Number.isSafeInteger(end) || start < 1 || start > end) {
		return null;
	}
	let next = start;
	let first = 0;
	for (const row of rows) {
		if (row.kind === "hunk" || row.kind === "meta") {
			next = start;
			continue;
		}
		const line = side === "OLD" ? row.old : row.next;
		if (line === next) {
			if (next === start) {
				first = row.offset;
			}
			if (next === end) {
				return { first, last: row.offset };
			}
			next += 1;
		}
	}
	return null;
}

function DiffLines({
	partLink,
	notes,
	linkSide,
	lines,
	children,
	text,
	annotation,
	selection,
	split = false,
	location,
	thread,
	review,
	register,
}: GitHubDiffData & {
	partLink?: ItemLinks["partLink"];
	children?: ReactNode;
	split?: boolean;
	review?: LineReview;
	register?: Register;
}) {
	const rows =
		lines !== undefined && lines.length > 0
			? lines.map((row, offset) => ({ ...diffLine(row), offset }))
			: diffRows(text);
	const targetSide = linkSide ?? selection?.side ?? "NEW";
	function lineLink(side: "OLD" | "NEW", row?: DiffRow) {
		const coordinate = side === "NEW" ? row?.next : row?.old;
		if (!row || coordinate === undefined) {
			return;
		}
		if (partLink && location !== undefined && lines?.[row.offset]) {
			return partLink(`file:${location}:${side}:${coordinate}`);
		}
		return side === targetSide ? lines?.[row.offset]?.url : undefined;
	}
	const anchor = thread?.anchor;
	const sameFile = thread !== undefined && thread.location === location;
	const lineIndex =
		anchor && sameFile
			? (anchorRange(rows, anchor.side, anchor.startLine ?? anchor.line, anchor.line)?.last ?? -1)
			: -1;
	const range =
		selection && anchorRange(rows, selection.side, selection.startLine, selection.endLine);
	const reviewIndex = range?.last ?? -1;
	const highlighted = range ? selection : undefined;
	const original =
		range && review?.suggestion !== undefined
			? rows
					.slice(range.first, range.last + 1)
					.filter((row) => selectedSide(row, highlighted))
					.map((row) => row.line.slice(1))
					.join("\n")
			: undefined;
	function replyAt(index?: number, other?: number) {
		const first = index === undefined ? undefined : lines?.[index];
		const second = other === undefined ? undefined : lines?.[other];
		const here = first && notes?.get(first);
		const adjacent = second && first !== second ? notes?.get(second) : undefined;
		const showThread = thread !== undefined && (lineIndex === index || lineIndex === other);
		const showReview = review !== undefined && (reviewIndex === index || reviewIndex === other);
		const showNote = children != null && (reviewIndex === index || reviewIndex === other);
		if (!showThread && !showReview && !showNote && !here && !adjacent) {
			return null;
		}
		return (
			<div className={cn(s.base, s.stack, d.thread)} dir="auto">
				{index === -1 && showReview && !selection && (
					<small className={s.muted}>No line range was supplied for this review.</small>
				)}
				{index === -1 && (showThread || selection !== undefined) && (
					<small className={s.muted}>
						{showThread && !sameFile
							? "The reviewed file does not match this excerpt."
							: "The excerpt has no matching line range."}
					</small>
				)}
				{thread && showThread && (
					<GitHubReviewThread thread={thread} register={register} inline={sameFile} />
				)}
				{review && showReview && (
					<Review
						review={review}
						original={original}
						register={register}
						start={reviewIndex < 0 ? undefined : selection?.startLine}
					/>
				)}
				{showNote && children}
				{here}
				{adjacent}
			</div>
		);
	}

	let digits = 0;
	for (const row of rows) {
		digits = Math.max(digits, String(row.old ?? "").length, String(row.next ?? "").length);
	}
	return (
		<div
			className={d.diff}
			dir="ltr"
			style={{ "--digits": linkedGutter(lines) ?? `${digits + 1}ch` }}
		>
			{split
				? pairs(rows).map(({ before, after, full }, index) =>
						full ? (
							<div key={index} data-side={full.kind} className={d.line}>
								<span className={d.hunk} aria-hidden />
								<code className={d.content}>{full.line}</code>
							</div>
						) : (
							<Fragment key={index}>
								<div
									className={d.pair}
									data-context={before?.kind === "context" || undefined}
									data-highlight={
										before?.kind === "context" ? selectedSide(before, highlighted) : undefined
									}
								>
									<Pane
										link={lineLink("OLD", before)}
										row={before}
										side="OLD"
										other={after}
										selection={highlighted}
									/>
									<Pane
										link={lineLink("NEW", after)}
										row={after}
										side="NEW"
										other={before}
										selection={highlighted}
									/>
								</div>
								{annotation && after?.next === annotation.line && (
									<GitHubAnnotation annotation={annotation} />
								)}
								{replyAt(before?.offset, after?.offset)}
							</Fragment>
						),
					)
				: rows.map((row) => {
						const { line, offset, kind, old, next } = row;
						const start = kind === "add" ? offset - 1 : offset;
						const single =
							rows[start - 1]?.kind !== "del" &&
							rows[start]?.kind === "del" &&
							rows[start + 1]?.kind === "add" &&
							rows[start + 2]?.kind !== "add";
						const other = kind === "add" ? start : start + 1;
						const selected = selectedSide(row, highlighted);
						return (
							<Fragment key={offset}>
								<div className={d.line} data-side={kind} data-selected={selected}>
									{kind === "hunk" ? (
										<span className={d.hunk} aria-hidden />
									) : (
										<>
											<LineNumber
												side="OLD"
												link={lineLink("OLD", row)}
												value={old}
												selected={selected === "OLD" ? selected : undefined}
											/>
											<LineNumber
												side="NEW"
												link={lineLink("NEW", row)}
												value={next}
												selected={selected === "NEW" ? selected : undefined}
											/>
										</>
									)}
									<code className={d.content}>
										<CodeLine line={line} other={single ? rows[other]?.line : undefined} />
									</code>
								</div>
								{annotation && annotation.line === next && (
									<GitHubAnnotation annotation={annotation} />
								)}
								{replyAt(offset)}
							</Fragment>
						);
					})}
			{replyAt(-1)}
		</div>
	);
}

export interface GitHubDiffData {
	text: string;
	lines?: readonly EvidenceLine[];
	notes?: LineNotes;
	url?: string;
	linkSide?: "OLD" | "NEW";
	location?: string;
	changes?: GitHubDiffStatData;
	viewed?: boolean;
	thread?: GitHubThread;
	annotation?: GitHubAnnotationData;
	selection?: { side: "OLD" | "NEW"; startLine: number; endLine: number };
}
export function GitHubDiff({
	metadata,
	children,
	diff,
	review,
	partLink,
	layout = "unified",
	register = "native",
}: {
	diff: GitHubDiffData;
	partLink?: ItemLinks["partLink"];
	metadata?: ReactNode;
	children?: ReactNode;
	review?: LineReview;
	layout?: "unified" | "split";
	register?: Register;
}) {
	const { location, text, changes, thread, viewed } = diff;
	return (
		<div className={cn(s.base, s.frame)}>
			<div className={cn(s.box, d.file, register === "compact" && s.compact)}>
				{(location !== undefined || changes !== undefined || viewed === true) && (
					<div className={cn(s.head, s.group)}>
						<FileCodeIcon />
						{location !== undefined && (
							<code className={s.grow} dir="ltr">
								{partLink ? (
									<InlineLink render={partLink(`file:${location}`)} tone="inherit">
										{pathWithBreaks(location)}
									</InlineLink>
								) : (
									<ProviderLink href={diff.url}>{pathWithBreaks(location)}</ProviderLink>
								)}
							</code>
						)}
						{metadata}
						{changes && <GitHubDiffStat changes={changes} />}
						{viewed === true && (
							<span className={s.line}>
								<CheckIcon className={cn(s.ink, s.green)} />
								Viewed
							</span>
						)}
					</div>
				)}
				{(diff.lines?.length !== 0 ||
					text !== "" ||
					thread != null ||
					review != null ||
					children != null) && (
					<DiffLines
						partLink={partLink}
						linkSide={diff.linkSide}
						lines={diff.lines}
						notes={diff.notes}
						thread={thread}
						location={location}
						review={review}
						register={register}
						split={layout === "split"}
						text={text}
						annotation={diff.annotation}
						selection={diff.selection}
					>
						{children}
					</DiffLines>
				)}
			</div>
		</div>
	);
}
export interface GitHubLogData {
	text: string;
	location?: string;
	startLine?: number;
	errorLines?: readonly number[];
}
export function GitHubLog({
	log,
	register = "native",
}: {
	log: GitHubLogData;
	register?: Register;
}) {
	const { text, location, startLine, errorLines } = log;
	return (
		<div className={cn(s.base, s.box, d.log, register === "compact" && s.compact)}>
			{location !== undefined && (
				<div className={cn(s.group, d.logTitle)}>
					<TerminalIcon />
					<bdi>{location}</bdi>
				</div>
			)}
			<div className={d.output} dir="ltr">
				{text.split(/\r?\n/u).map((line, i) => {
					const n = startLine === undefined ? undefined : startLine + i;
					return (
						<div
							className={d.logLine}
							key={i}
							data-error={(n !== undefined && errorLines?.includes(n) === true) || undefined}
						>
							{n !== undefined && <span>{n}</span>}
							<code>{line}</code>
						</div>
					);
				})}
			</div>
		</div>
	);
}
