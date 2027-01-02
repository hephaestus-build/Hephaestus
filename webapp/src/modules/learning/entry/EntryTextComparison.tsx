import { type ReactNode, useId } from "react";
import type { ShownText } from "@/api/types.gen";

import {
	type DiffLine,
	entryTextDifference,
	differingParts,
	foldUnchanged,
	type SkippedLines,
} from "./entry-text-difference";
import type { ChangedFact } from "./text-facts";

export interface EntryTextComparisonProps {
	/** The text that members see now. */
	ours: ShownText;
	/** The text that can take its place. */
	offered: ShownText;
	/** What differs outside the two texts, such as what helps. It shows after the facts. */
	beside?: readonly ChangedFact[];
}

const NOTHING_BESIDE: readonly ChangedFact[] = [];

/**
 * What a new text changes in ours: the name, the summary, the facts beside them, the lines of the
 * page and the pictures. A part that does not differ does not show.
 */
export function EntryTextComparison({
	ours,
	offered,
	beside = NOTHING_BESIDE,
}: EntryTextComparisonProps) {
	const difference = entryTextDifference(ours, offered);
	if (differingParts(difference).length === 0 && beside.length === 0) {
		return <p className="text-sm text-muted-foreground">The new text is the same as ours.</p>;
	}
	const { added, removed, changed } = difference.pictures;
	const pictures = [
		...added.map((fileName) => ({ fileName, change: "new" })),
		...changed.map((fileName) => ({ fileName, change: "drawn again" })),
		...removed.map((fileName) => ({ fileName, change: "no longer there" })),
	];
	return (
		<div className="min-w-0 space-y-4 text-sm">
			<p className="text-muted-foreground">
				A line with − is ours. A line with + is new and takes its place.
			</p>
			{difference.name && (
				<ChangedPart
					label="Name"
					lines={[
						{ change: "OURS", text: ours.name },
						{ change: "NEW", text: offered.name },
					]}
				/>
			)}
			{difference.summary && (
				<ChangedPart
					label="Summary"
					lines={[
						{ change: "OURS", text: ours.summary },
						{ change: "NEW", text: offered.summary },
					]}
				/>
			)}
			{[...difference.facts, ...beside].map(({ label, ours: before, offered: after }) => (
				<ChangedPart
					key={label}
					label={label}
					lines={[
						...(before === null ? [] : [{ change: "OURS" as const, text: before }]),
						...(after === null ? [] : [{ change: "NEW" as const, text: after }]),
					]}
				/>
			))}
			{difference.page === "TOO_LONG" && (
				<Part label="Page">
					<p className="text-muted-foreground">
						The two pages differ. They are too long to compare line by line, so no comparison shows
						here.
					</p>
				</Part>
			)}
			{difference.page !== null && difference.page !== "TOO_LONG" && (
				<ChangedPart label="Page" lines={foldUnchanged(difference.page)} source />
			)}
			{pictures.length > 0 && (
				<Part label="Pictures">
					<ul className="space-y-1">
						{pictures.map((picture) => (
							<li key={picture.fileName} className="wrap-anywhere">
								<span className="font-mono text-xs">{picture.fileName}</span>
								<span className="text-muted-foreground">: {picture.change}</span>
							</li>
						))}
					</ul>
				</Part>
			)}
		</div>
	);
}

function Part({ label, children }: { label: string; children: ReactNode }) {
	const id = useId();
	return (
		<div role="group" aria-labelledby={id} className="min-w-0 space-y-2">
			<h3 id={id} className="font-semibold">
				{label}
			</h3>
			{children}
		</div>
	);
}

function ChangedPart({
	label,
	lines,
	source = false,
}: {
	label: string;
	lines: readonly (DiffLine | SkippedLines)[];
	/** The lines are Markdown as the admin wrote it. */
	source?: boolean;
}) {
	return (
		<Part label={label}>
			<div
				className={
					source
						? "overflow-hidden rounded-lg border font-mono text-xs/5"
						: "overflow-hidden rounded-lg border"
				}
			>
				{lines.map((line, index) => (
					<ComparedLine key={index} line={line} />
				))}
			</div>
		</Part>
	);
}

const ROW = "grid grid-cols-[1.75rem_minmax(0,1fr)]";
const MARK = "border-e text-center select-none";
const TEXT = "min-h-[1lh] px-3 py-0.5 whitespace-pre-wrap wrap-anywhere";

function ComparedLine({ line }: { line: DiffLine | SkippedLines }) {
	if (line.change === "SKIPPED") {
		return (
			<div className="border-y bg-muted/50 px-3 py-1 font-sans text-xs text-muted-foreground first:border-t-0 last:border-b-0">
				{line.count} lines without a change
			</div>
		);
	}
	if (line.change === "SAME") {
		return (
			<div className={`${ROW} text-muted-foreground`}>
				<span className={MARK} />
				<span className={TEXT}>{line.text}</span>
			</div>
		);
	}
	return (
		<div className={`${ROW} ${line.change === "NEW" ? "bg-success-wash" : "bg-muted"}`}>
			<span aria-hidden className={`${MARK} py-0.5`}>
				{line.change === "NEW" ? "+" : "−"}
			</span>
			<span className={TEXT}>
				<span className="sr-only">{line.change === "NEW" ? "New: " : "Ours: "}</span>
				{line.text}
			</span>
		</div>
	);
}
