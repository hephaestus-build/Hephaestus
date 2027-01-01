import { expect, it } from "vitest";
import type { WorkAnchor } from "@/api/types.gen";
import { commentLine } from "./scm-conversation";

const path = "src/route.ts";
const sha = "4".repeat(40);
const anchor = { path, sha, line: 8, side: "RIGHT", original: false } satisfies WorkAnchor;
const thread = { id: "1", comments: [], anchor };
const lines = [
	{ oldLine: 8, text: "return route;" },
	{ newLine: 8, text: "return reload(route);" },
	{ newLine: 10, text: "}" },
];
const changes = {
	baseSha: "1".repeat(40),
	headSha: sha,
	partial: true,
	files: [{ path, status: "modified", partial: true, lines }],
};

it("distinguishes an original line from its replacement in the same patch", () => {
	expect(commentLine(changes, thread)).toBe(lines[1]);
	expect(commentLine(changes, { ...thread, anchor: { ...anchor, side: "LEFT" } })).toBe(lines[0]);
});

it("keeps a discussion outside the diff when its full range is not in this revision", () => {
	for (const change of [
		{ sha: changes.baseSha },
		{ path: "other/route.ts" },
		{ original: true },
		{ startLine: 8, line: 10 },
		{ line: 9 },
	]) {
		expect(commentLine(changes, { ...thread, anchor: { ...anchor, ...change } })).toBeUndefined();
	}
	expect(commentLine(changes, { ...thread, outdated: true })).toBeUndefined();
	expect(commentLine(changes, { ...thread, anchor: undefined })).toBeUndefined();
});
