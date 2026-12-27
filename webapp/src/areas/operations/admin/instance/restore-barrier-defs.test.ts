import { describe, expect, it } from "vitest";

import {
	ActionKindSchema,
	FeedbackSendActionSchema,
	RestoreOutcomeSchema,
} from "@/api/schemas.gen";

import {
	RESTORE_OUTCOME_DEFS,
	RESTORE_SEND_KIND_LABELS,
	RESTORE_WORK_COMMENT_LABELS,
	restoreSendLabel,
} from "./restore-barrier-defs";

describe("restore barrier words", () => {
	it("names every check outcome that the API lists", () => {
		expect(Object.keys(RESTORE_OUTCOME_DEFS).sort()).toStrictEqual(
			[...RestoreOutcomeSchema.examples].sort(),
		);
	});

	it("names every kind of send that the API lists", () => {
		expect(Object.keys(RESTORE_SEND_KIND_LABELS).sort()).toStrictEqual(
			[...ActionKindSchema.examples].sort(),
		);
	});

	it("names every operation of a comment on the work that the API lists", () => {
		expect(Object.keys(RESTORE_WORK_COMMENT_LABELS).sort()).toStrictEqual(
			[...FeedbackSendActionSchema.examples].sort(),
		);
	});

	it.each([
		["WORK_COMMENT", "EDIT", "Feedback correction"],
		["WORK_COMMENT", "RETRACT", "Feedback removed or put back"],
		["WORK_COMMENT", "OPERATION_OF_A_NEWER_SERVER", "Feedback on the work"],
		["EMAIL", undefined, "Email"],
		["KIND_OF_A_NEWER_SERVER", undefined, "Other send"],
	])("calls a send of %s with the operation %s “%s”", (kind, operation, label) => {
		expect(restoreSendLabel({ kind, operation })).toBe(label);
	});
});
