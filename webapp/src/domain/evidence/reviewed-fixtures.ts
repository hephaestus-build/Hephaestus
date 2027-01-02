import type { EvidencePiece } from "@/api/types.gen";
import { daysBefore } from "@/stories/story-clock";
import { diff } from "./fixtures";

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
