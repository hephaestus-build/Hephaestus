import type { ReactNode } from "react";
import type { EvidenceLine, WorkReviewThread, WorkChanges } from "@/api/types.gen";

export type LineNotes = ReadonlyMap<EvidenceLine, ReactNode[]>;

/** A path and a line number can also occur on a later revision. */
export function commentLine(
	changes: WorkChanges | undefined,
	{ anchor, outdated }: WorkReviewThread,
) {
	if (
		!changes ||
		!anchor ||
		anchor.original ||
		outdated === true ||
		anchor.sha !== changes.headSha ||
		anchor.line <= 0 ||
		!["LEFT", "RIGHT"].includes(anchor.side)
	) {
		return;
	}
	const file = changes.files.find(({ path }) => path === anchor.path);
	const number = anchor.side === "LEFT" ? "oldLine" : "newLine";
	const start = anchor.startLine ?? anchor.line;
	if (!file || start < 1 || start > anchor.line) {
		return;
	}
	const range = file.lines.filter((row) => {
		const value = row[number];
		return value !== undefined && value >= start && value <= anchor.line;
	});
	if (
		range.length !== anchor.line - start + 1 ||
		range.some((row, i) => row[number] !== start + i)
	) {
		return;
	}
	return range.at(-1);
}
