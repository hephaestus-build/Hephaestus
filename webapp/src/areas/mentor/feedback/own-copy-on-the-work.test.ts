import { describe, expect, it } from "vitest";

import type { FeedbackCard, FeedbackCopySummary, ItemRef } from "@/api/types.gen";

import { toCopyOnTheWork, toCopySummary } from "./own-copy-on-the-work";

const item: ItemRef = { id: "pr-42", kind: "PULL_REQUEST", label: "#42" };
const read = { revision: "rev-1", item, allowedCommands: [] };
const words = { notes: [] };

describe("the card read as the copy on the work", () => {
	it("keeps the revision and offers only the commands that the server lists for the whole copy", () => {
		const copy = toCopyOnTheWork({
			...read,
			copyState: "POSTED",
			// A problem command is never a card-level one, and a command of a newer server has no words.
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- An open code that a newer server sends, which the generated union cannot name.
			allowedCommands: ["WITHDRAW", "EXCLUDE_PROBLEM", "SOMETHING_NEW" as "WITHDRAW"],
			postedAt: new Date("2026-12-01T10:00:00Z"),
			copies: [],
			problems: [],
		});

		expect(copy.revision).toBe("rev-1");
		expect(copy.allowedCommands).toStrictEqual(["WITHDRAW"]);
	});

	it("keeps how far an edit of a posted copy is", () => {
		const posted = {
			...read,
			copyState: "POSTED",
			postedAt: new Date("2026-12-01T10:00:00Z"),
			copies: [],
			problems: [],
		} satisfies FeedbackCard;

		expect(toCopyOnTheWork({ ...posted, edit: "PARTIAL" })).toMatchObject({ edit: "PARTIAL" });
		expect(toCopyOnTheWork(posted)).toMatchObject({ edit: undefined });
	});

	it("offers no exclusion, since the card read does not say whether one applies", () => {
		const copy = toCopyOnTheWork({
			...read,
			copyState: "STAGED",
			words,
			problems: [{ problemId: "p-1", label: "A refund of zero is not tested" }],
		});

		expect(copy).toMatchObject({
			copyState: "STAGED",
			problems: [{ problemId: "p-1", excluded: false, exclusionAllowed: false }],
		});
	});

	it("carries the command that is open, and nothing else", () => {
		const copy = toCopyOnTheWork({
			...read,
			copyState: "WITHHELD",
			reason: "NOT_COMPOSED",
			pendingCommand: {
				state: "PENDING",
				operationId: "op-1",
				command: "REQUEST_NEW_COPY",
				confirmedAt: new Date("2026-12-01T10:00:00Z"),
			},
		});

		expect(copy.pendingCommand).toStrictEqual({ command: "REQUEST_NEW_COPY" });
	});

	it("reads a composed copy that missed its deadline with its words", () => {
		expect(toCopyOnTheWork({ ...read, copyState: "DEADLINE_PASSED", words })).toMatchObject({
			copyState: "DEADLINE_PASSED",
			composed: true,
			words,
		});
	});

	it("reads a copy that a later review updated, with no command of its own", () => {
		expect(toCopyOnTheWork({ ...read, copyState: "UPDATED_LATER" })).toStrictEqual({
			revision: "rev-1",
			allowedCommands: [],
			pendingCommand: undefined,
			copyState: "UPDATED_LATER",
			item,
		});
	});

	it("reads a removal that the person asked for, before and after the comment is gone", () => {
		expect(toCopyOnTheWork({ ...read, copyState: "REMOVAL_ASKED" }).copyState).toBe(
			"REMOVAL_ASKED",
		);
		expect(toCopyOnTheWork({ ...read, copyState: "REMOVED" }).copyState).toBe("REMOVED");
	});

	it.each(["APPROVAL_REQUIRED", "SOMETHING_NEW"])(
		"reads the copy state %s as one this page cannot show, with no words or problems",
		(copyState) => {
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- An open code that a newer server sends, which the generated union cannot name.
			const copy = toCopyOnTheWork({ ...read, copyState } as unknown as FeedbackCard);

			expect(copy).toStrictEqual({
				revision: "rev-1",
				allowedCommands: [],
				pendingCommand: undefined,
				copyState: "UNKNOWN",
				item,
			});
		},
	);
});

describe("the page's summary of a card's copy", () => {
	it("keeps the state, a staged copy's deadline and whether a comment can go", () => {
		const deadline = new Date("2026-12-01T14:00:00Z");

		expect(toCopySummary({ state: "STAGED", deadline, removable: true })).toStrictEqual({
			copyState: "STAGED",
			deadlineAt: deadline,
			removable: true,
		});
	});

	it("reads the summary of a copy that a later review updated", () => {
		expect(
			toCopySummary({ state: "UPDATED_LATER", deadline: null, removable: false }).copyState,
		).toBe("UPDATED_LATER");
	});

	it.each(["APPROVAL_REQUIRED", "SOMETHING_NEW"])(
		"reads the summary state %s as one this page cannot show",
		(state) => {
			// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- An open code that a newer server sends, which the generated union cannot name.
			const summary = toCopySummary({
				state,
				deadline: null,
				removable: false,
			} as unknown as FeedbackCopySummary);

			expect(summary.copyState).toBe("UNKNOWN");
		},
	);
});
