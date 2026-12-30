import { createContext, type ReactNode, type Dispatch, type SetStateAction } from "react";
import type { EvidenceDiff, EvidenceLine, WorkReviewThread, WorkChanges } from "@/api/types.gen";

export type LineNotes = ReadonlyMap<EvidenceLine, ReactNode[]>;

/** A path and a line number can also occur on a later revision. */
export function commentLine(
	changes: WorkChanges | undefined,
	{ anchor, outdated }: Pick<WorkReviewThread, "anchor" | "outdated">,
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

export function citedLine(changes: WorkChanges, piece: EvidenceDiff) {
	if (
		piece.version === undefined ||
		piece.version.trim() === "" ||
		piece.version !== changes.headSha ||
		(piece.side !== "OLD" && piece.side !== "NEW") ||
		piece.comment ||
		piece.thread ||
		piece.suggestion !== undefined
	) {
		return;
	}
	return commentLine(changes, {
		anchor: {
			original: false,
			sha: piece.version,
			path: piece.path,
			line: piece.endLine,
			startLine: piece.startLine,
			side: piece.side === "OLD" ? "LEFT" : "RIGHT",
		},
	});
}

export interface LineFinding {
	id: string;
	line: EvidenceLine;
	note: ReactNode;
}
export const ReviewLines = createContext<{
	changes: WorkChanges;
	/** Nearby lines give context. Only the exact side and line can carry the selected finding. */
	focus?: { line: EvidenceLine; side?: "OLD" | "NEW" };
	onNavigate?: () => void;
	setFindings: Dispatch<SetStateAction<LineFinding[]>>;
} | null>(null);
