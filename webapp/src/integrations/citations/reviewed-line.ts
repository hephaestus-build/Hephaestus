import type { EvidenceDiff, EvidencePiece } from "@/api/types.gen";
import { codeCitationLocator } from "@/components/practice-vocabulary/evidence-source-defs";
import { hasText } from "@/lib/text";

// A stored quotation can be a substring. Only the admitted patch supplies the complete line.
function selectedLine(piece: EvidenceDiff) {
	if (piece.lines.length > 0) {
		const selected = piece.lines.filter(({ newLine }) => newLine === piece.startLine);
		return selected.length === 1 ? (selected[0]?.text ?? null) : null;
	}
	const [header, ...lines] = piece.hunk.split(/\r?\n/u);
	const range = /^@@ -\d+(?:,\d+)? \+(?<start>\d{1,9})(?:,(?<count>\d+))? @@/u.exec(
		header ?? "",
	)?.groups;
	if (!range) {
		return null;
	}
	let line = Number(range.start);
	if (piece.startLine < line || piece.startLine >= line + Number(range.count ?? 1)) {
		return null;
	}
	for (const row of lines) {
		if (row.startsWith("-") || row === String.raw`\ No newline at end of file`) {
			continue;
		}
		if (!row.startsWith("+") && !row.startsWith(" ")) {
			return null;
		}
		if (line === piece.startLine) {
			return row.slice(1);
		}
		line += 1;
	}
	return null;
}

/** For two admitted occurrences on the same item, compare the reviewed lines directly. Each source hunk compares against its own base. */
export function reviewedLineDiff(before: EvidencePiece, after: EvidencePiece) {
	if (
		before.kind !== "DIFF" ||
		after.kind !== "DIFF" ||
		!hasText(before.version) ||
		!hasText(after.version) ||
		before.version === after.version ||
		before.comment ||
		after.comment ||
		before.suggestion !== undefined ||
		after.suggestion !== undefined ||
		before.side !== "NEW" ||
		after.side !== "NEW" ||
		!hasText(before.path) ||
		before.path !== after.path ||
		!Number.isSafeInteger(before.startLine) ||
		before.startLine < 1 ||
		before.startLine !== before.endLine ||
		after.startLine !== after.endLine ||
		before.startLine !== after.startLine
	) {
		return;
	}
	const previous = selectedLine(before);
	const next = selectedLine(after);
	if (previous === null || next === null || previous === next) {
		return;
	}
	const line = before.startLine;
	return {
		kind: "diff" as const,
		location: codeCitationLocator(before),
		text: `@@ -${line} +${line} @@\n-${previous}\n+${next}`,
	};
}
