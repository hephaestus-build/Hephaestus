import { describe, expect, it } from "vitest";

import { noteLocation, withdrawnText, withheldReasonText } from "./copy-on-the-work";

describe("the copy on the work's open codes", () => {
	it("names who took the copy off, and names no one for an actor this build does not know", () => {
		expect(withdrawnText("PERSON")).toBe("You took the copy off the work.");
		expect(withdrawnText("ADMIN")).toBe("An admin took the copy off the work.");
		expect(withdrawnText("RETENTION")).toBe("The copy was taken off the work.");
	});

	it("says nothing more for a withheld reason that has no sentence of its own", () => {
		expect(withheldReasonText("ITEM_MERGED")).toBe("The work was merged first.");
		expect(withheldReasonText("SOMETHING_NEW")).toBeUndefined();
		// Approve first ended, so a rejection has no sentence about an approval.
		expect(withheldReasonText("REJECTED")).toBeUndefined();
	});
});

describe("where a note sits", () => {
	it("names a file note by its path, and a line note by its path and lines", () => {
		expect(noteLocation({ kind: "FILE_NOTE", path: "docs/a.md", body: "b" })).toBe("docs/a.md");
		const line = { kind: "LINE_NOTE", path: "a.ts", side: "RIGHT", body: "b" } as const;
		expect(noteLocation({ ...line, startLine: 4, endLine: 4 })).toBe("a.ts, line 4");
		expect(noteLocation({ ...line, startLine: 4, endLine: 9 })).toBe("a.ts, lines 4 to 9");
	});
});
