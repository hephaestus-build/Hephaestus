import { describe, expect, it } from "vitest";

import {
	copyEditText,
	copySummaryText,
	type CopySummary,
	noteLocation,
	withdrawnText,
	withheldReasonText,
} from "./copy-on-the-work";

describe("the copy on the work's open codes", () => {
	it("names who took the copy off, and names no one for an actor this build does not know", () => {
		expect(withdrawnText("PERSON")).toBe("You took the copy off the work.");
		expect(withdrawnText("ADMIN")).toBe("An admin took the copy off the work.");
		expect(withdrawnText("RETENTION")).toBe("The copy was taken off the work.");
	});

	it.each<[CopySummary, string]>([
		[{ copyState: "STAGED" }, "The copy is ready. Hephaestus posts it on the work."],
		[
			{ copyState: "STAGED", deadlineAt: new Date("2026-09-10T14:00:00Z") },
			"The copy is ready. Hephaestus posts it on the work. If posting has not started by 2026-09-10T14:00:00.000Z, the copy is not posted.",
		],
		[{ copyState: "POSTING" }, "Hephaestus is posting the copy on the work."],
		[
			{ copyState: "READBACK_FAILED" },
			"Hephaestus could not confirm that the copy is on the work. An admin can check it again.",
		],
		[{ copyState: "POSTED" }, "The copy is on the work."],
		[{ copyState: "WITHDRAWN" }, "You took the copy off the work."],
		[{ copyState: "DEADLINE_PASSED" }, "The copy was not posted in time."],
		[{ copyState: "WITHHELD" }, "The copy was not posted on the work."],
		[
			{ copyState: "UPDATED_LATER" },
			"A later review of this work updated the copy. Use the newer card for this work to manage it.",
		],
		[
			{ copyState: "REMOVAL_ASKED" },
			"You asked Hephaestus to remove its comment. Until the removal is confirmed, the comment can still be on your work.",
		],
		[{ copyState: "REMOVED" }, "Hephaestus removed its comment from your work, as you asked."],
		[{ copyState: "UNKNOWN" }, "The copy on the work has a state that this page cannot show."],
	])("says the copy of a closed card in one line: %o", (summary, line) => {
		expect(copySummaryText(summary, (date) => date.toISOString())).toBe(line);
	});

	it("says how far an edit is, and nothing for a state this build does not know", () => {
		expect(copyEditText("RUNNING")).toBe(
			"Hephaestus is changing it. Until it finishes, a comment can still show the earlier words.",
		);
		expect(copyEditText("SOMETHING_NEW")).toBeUndefined();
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
