import { describe, expect, it } from "vitest";
import type { EvidenceDiff } from "@/api/types.gen";
import { diff } from "./fixtures";
import { reviewedLineDiff } from "./reviewed-line";

const earlier: EvidenceDiff = { ...diff, comment: undefined, suggestion: undefined };
const later: EvidenceDiff = {
	...earlier,
	version: "second",
	hunk: "@@ -42,3 +42,3 @@\n export function overnight(arrival, departure) {\n-  return false;\n+  return arrival < departure;\n }",
};

describe("a change at the reviewed line", () => {
	it("uses only the selected lines from the two reviewed versions", () => {
		expect(reviewedLineDiff(earlier, later)?.text).toBe(
			"@@ -43 +43 @@\n-  return arrival <= departure;\n+  return arrival < departure;",
		);
	});
	it.each([
		{ path: "different.ts" },
		{ startLine: 42, endLine: 42 },
		{ endLine: 44 },
		{ side: "OLD" as const },
		{ version: earlier.version },
		{ hunk: "-  return false;\n+  return arrival < departure;" },
		{ hunk: "@@ -43 +44 @@\n+  return arrival < departure;" },
		{ hunk: "@@ -42 +42 @@\n keep\n+  return arrival < departure;" },
		{ hunk: earlier.hunk },
		{ comment: diff.comment },
	])("keeps the original excerpts for %o", (difference) => {
		expect(reviewedLineDiff(earlier, { ...later, ...difference })).toBeUndefined();
	});
});
