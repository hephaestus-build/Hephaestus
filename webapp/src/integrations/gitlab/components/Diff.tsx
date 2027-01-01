import { cn } from "cn";
import { Fragment, type ReactElement, type ReactNode } from "react";
import type { EvidenceLine } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { diffLine, linkedGutter } from "@/integrations/citations/diff-line";
import type { Register, ItemLinks } from "@/integrations/define-integration";
import { DocCode } from "@/integrations/gitlab/foundations/glyphs";
import { pathWithBreaks } from "@/integrations/items/path-text";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import type { LineNotes } from "@/integrations/items/scm-conversation";
import { GitLabLineRange, validRange, type Selection } from "./LineRange";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Diff {
	text: string;
	lines?: readonly EvidenceLine[];
	notes?: LineNotes;
	url?: string;
	linkSide?: "OLD" | "NEW";
	location?: string;
	selection?: Selection;
	/** Facts about the file at the end of its bar, such as its status and its line counts. */
	meta?: ReactNode;
}

// A suggestion can supply the start lines. Other excerpts need a hunk header before we number them.
function diffLines(input: string, offsets?: { old: number; next: number }) {
	let before = offsets?.old;
	let after = offsets?.next;
	return input.split(/\r?\n/u).map((text, index) => {
		const header = /^@@ -(?<old>\d{1,9})(?:,\d+)? \+(?<next>\d{1,9})(?:,\d+)? @@/u.exec(text);
		if (header?.groups) {
			before = Number(header.groups.old);
			after = Number(header.groups.next);
			return { text, index, type: "header" };
		}
		if (text.startsWith("diff --git ") || text.startsWith("index ")) {
			before = undefined;
			after = undefined;
		}
		if (before === undefined && /^(?:---|\+\+\+) /u.test(text)) {
			return { text, index, type: "header" };
		}
		const add = text.startsWith("+");
		const del = text.startsWith("-");
		const context = text.startsWith(" ");
		const old = del || context ? before : undefined;
		const next = add || context ? after : undefined;
		if (old !== undefined) {
			before = old + 1;
		}
		if (next !== undefined) {
			after = next + 1;
		}
		const change = add ? "add" : "context";
		return { text, index, type: del ? "del" : change, old, next };
	});
}

export function GitLabDiff({
	partLink,
	diff,
	register,
	offsets,
	children,
}: {
	children?: ReactElement;
	partLink?: ItemLinks["partLink"];
	diff: Diff;
	register: Register;
	offsets?: { old: number; next: number };
}) {
	const { selection } = diff;
	const gutter = linkedGutter(diff.lines);
	const targetSide = diff.linkSide ?? selection?.side ?? "NEW";
	function selected(old?: number, next?: number) {
		if (!validRange(selection)) {
			return;
		}
		const line = selection.side === "NEW" ? next : old;
		return line !== undefined && line >= selection.startLine && line <= selection.endLine
			? selection.side
			: undefined;
	}
	const lines =
		diff.lines !== undefined && diff.lines.length > 0
			? diff.lines.map((row, index) => {
					const { old, next, kind: type, line: text } = diffLine(row);
					return { old, next, type, text, index };
				})
			: diffLines(diff.text, offsets);
	const end = validRange(selection)
		? lines.findIndex(
				(line) => (selection.side === "NEW" ? line.next : line.old) === selection.endLine,
			)
		: -1;
	function numberLink(side: "OLD" | "NEW", line: (typeof lines)[number]) {
		const value = side === "OLD" ? line.old : line.next;
		if (value === undefined) {
			return null;
		}
		if (partLink && diff.location !== undefined && diff.lines?.[line.index]) {
			return (
				<InlineLink
					render={partLink(`file:${diff.location}:${side}:${value}`)}
					aria-label={`${side === "OLD" ? "Original" : "New"} line ${value}`}
					tone="inherit"
					className="inline-flex min-h-6 min-w-6 items-center justify-end whitespace-nowrap"
				>
					{value}
				</InlineLink>
			);
		}
		return (
			<ProviderLink
				className="justify-end whitespace-nowrap"
				href={side === targetSide ? diff.lines?.[line.index]?.url : undefined}
			>
				{value}
			</ProviderLink>
		);
	}
	function renderLines(rows: typeof lines) {
		return (
			<code dir="ltr" className={css.code} style={{ "--linked-gutter": gutter }}>
				{rows.map((line) => (
					<span
						className={css.line}
						data-change={line.type}
						data-selection={selected(line.old, line.next)}
						key={line.index}
					>
						<span>{numberLink("OLD", line)}</span>
						<span>{numberLink("NEW", line)}</span>
						<span>{line.text}</span>
					</span>
				))}
			</code>
		);
	}
	function annotatedLines() {
		if (!diff.notes || diff.notes.size === 0 || !diff.lines) {
			return renderLines(lines);
		}
		const parts: ReactNode[] = [];
		let start = 0;
		for (const [index, row] of diff.lines.entries()) {
			const comments = diff.notes.get(row);
			if (!comments) {
				continue;
			}
			parts.push(
				<Fragment key={index}>
					{renderLines(lines.slice(start, index + 1))}
					<div className={css.discussion}>{comments}</div>
				</Fragment>,
			);
			start = index + 1;
		}
		if (start === 0) {
			return renderLines(lines);
		}
		return (
			<>
				{parts}
				{start < lines.length && renderLines(lines.slice(start))}
			</>
		);
	}
	const split = children && end >= 0 ? end + 1 : lines.length;
	return (
		<div className={cn(css.base, css.panel, css.diff, register === "compact" && css.dense)}>
			{(diff.location !== undefined || (!children && validRange(selection))) && (
				<div dir="ltr" className={css.bar}>
					{diff.location !== undefined && (
						<>
							<DocCode />
							<bdi className={css.strong}>
								{partLink ? (
									<InlineLink render={partLink(`file:${diff.location}`)} tone="inherit">
										{pathWithBreaks(diff.location)}
									</InlineLink>
								) : (
									<ProviderLink href={diff.url}>{pathWithBreaks(diff.location)}</ProviderLink>
								)}
							</bdi>
						</>
					)}
					{!children && validRange(selection) && <GitLabLineRange selection={selection} />}
					{diff.meta}
				</div>
			)}
			{children ? renderLines(lines.slice(0, split)) : annotatedLines()}
			{children && (
				<div className={css.discussion}>
					{validRange(selection) && (
						<div className={css.commentRange}>
							{selection.startLine === selection.endLine ? "Comment on line" : "Comment on lines"}
							<GitLabLineRange selection={selection} />
						</div>
					)}
					{children}
				</div>
			)}
			{split < lines.length && renderLines(lines.slice(split))}
		</div>
	);
}

function logLevel(line: string) {
	if (line.startsWith("ERROR:")) {
		return "error";
	}
	return line.startsWith("$ ") ? "command" : undefined;
}
export function GitLabLog({
	log,
	register,
	start,
}: {
	log: Diff;
	register: Register;
	start?: number;
}) {
	return (
		<div
			dir="ltr"
			className={cn(css.base, css.panel, css.log, register === "compact" && css.dense)}
		>
			{log.location !== undefined && (
				<div className={css.bar}>
					<DocCode />
					<bdi className={css.strong}>{log.location}</bdi>
				</div>
			)}
			<code className={css.code}>
				{log.text.split(/\r?\n/u).map((line, i) => (
					<span key={i} className={css.logLine} data-level={logLevel(line)}>
						{start !== undefined && <span aria-hidden="true">{start + i}</span>}
						<span>{line}</span>
					</span>
				))}
			</code>
		</div>
	);
}
