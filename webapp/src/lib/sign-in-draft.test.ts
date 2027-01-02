import { beforeEach, expect, it } from "vitest";
import { z } from "zod";

import { readDraft, saveDraft } from "./sign-in-draft";

beforeEach(() => sessionStorage.clear());

/** A draft of this moment with other fields, as a browser could hold it. */
function stored(fields: unknown) {
	saveDraft("valid", { scope: "file:abc123", workspaceVisible: true });
	const { time } = z
		.object({ time: z.number() })
		.parse(JSON.parse(String(sessionStorage.getItem("valid"))));
	return JSON.stringify({ time, fields });
}

it("keeps a Figma choice through the sign-in", () => {
	saveDraft("draft", { scope: "folder:104829371", workspaceVisible: false });

	expect(readDraft(String(sessionStorage.getItem("draft")))).toStrictEqual({
		scope: "folder:104829371",
		workspaceVisible: false,
	});
});

it.each([
	{ scope: "https://www.figma.com/design/abc123/Payment?node-id=6-7", workspaceVisible: true },
	{ scope: `file:${"a".repeat(129)}`, workspaceVisible: true },
	{ scope: "file:abc123" },
	{ scope: "file:abc123", workspaceVisible: "yes" },
])("reads no Figma choice from %j", (fields) => {
	expect(readDraft(stored(fields))).toBeNull();
});

it("stores nothing for a choice that is no file and no folder", () => {
	saveDraft("draft", { scope: "figd_example-token", workspaceVisible: true });

	expect(sessionStorage.getItem("draft")).toBeNull();
});
