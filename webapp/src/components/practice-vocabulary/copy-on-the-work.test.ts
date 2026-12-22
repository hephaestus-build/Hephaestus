import { describe, expect, it } from "vitest";

import { noteLocation, withdrawnText, withheldReasonText } from "./copy-on-the-work";

describe("the copy on the work's open codes", () => {
	it("names who took the copy off, and names no one for an actor this build does not know", () => {
		expect(withdrawnText("PERSON")).toBe("You took the copy off the work.");
		expect(withdrawnText("ADMIN")).toBe("An admin took the copy off the work.");
		expect(withdrawnText("RETENTION")).toBe("The copy was taken off the work.");
	});

	it("explains only a failed delivery, and says nothing more for any other withheld reason", () => {
		expect(withheldReasonText("DELIVERY_FAILED")).toBe(
			"Hephaestus checked, and it is not on the work.",
		);
		expect(withheldReasonText("SOMETHING_NEW")).toBeUndefined();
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
