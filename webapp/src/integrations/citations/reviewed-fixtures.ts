import type { EvidencePiece } from "@/api/types.gen";
import { daysBefore } from "@/stories/story-clock";
import { diff, passage } from "./fixtures";
import type { EvidenceState, OwnReaderProps } from "./readers";

export const priorId = "efa73638-690d-40c2-9ec8-0ab102545419";
export const nextId = "d1fcd57e-d90b-4c0b-a300-509a34e647c7";
export const problemId = "27898707-591e-418d-b35b-9564cd25bb72";
export const first = {
	kind: "DIFF",
	lines: [],
	source: diff.source,
	path: "src/fares.ts",
	side: "NEW",
	startLine: 43,
	endLine: 43,
	version: "e27a076644f4ee5bb29432736ba4afb210673d82",
	hunk: "@@ -42,3 +42,3 @@\n function discount(size) {\n-  return 10;\n+  return size > 6 ? 10 : 0;\n }",
	observedAt: daysBefore(2),
	omissions: [],
} satisfies EvidencePiece;
export const second = {
	...first,
	version: "c83e43937220ed42281582a92f2ea31f56644138",
	observedAt: daysBefore(1),
	hunk: "@@ -42,3 +42,3 @@\n function discount(size) {\n-  return 10;\n+  return size >= 6 ? 10 : 0;\n }",
};

export function readPair(a: EvidencePiece, b: EvidencePiece | EvidenceState) {
	return function Reader({ request: { resultId, locator }, children }: OwnReaderProps) {
		if (
			resultId === priorId &&
			locator.piece === "PROBLEM" &&
			locator.problemId === problemId &&
			locator.index === 0
		) {
			return children({ status: "ready", piece: a });
		}
		if (resultId === nextId && locator.piece === "CITATION" && locator.index === 0) {
			return children("status" in b ? b : { status: "ready", piece: b });
		}
		return children({ status: "ready", piece: { kind: "UNAVAILABLE" } });
	};
}

export const original = {
	...passage,
	version: "r41",
	observedAt: first.observedAt,
	text: "Show the date beside the departure time.",
	quote: "Show the date beside the departure time.",
};
export const revision = { ...passage, version: "r42", observedAt: second.observedAt };
