import { describe, expect, it } from "vitest";

import { ActionKindSchema, RestoreOutcomeSchema } from "@/api/schemas.gen";

import { RESTORE_OUTCOME_DEFS, RESTORE_SEND_KIND_LABELS } from "./restore-barrier-defs";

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
});
