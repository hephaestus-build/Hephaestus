import { describe, expect, it } from "vitest";

import { PracticeSyncStatusSchema } from "@/api/schemas.gen";

import { PRACTICE_SYNC_STATUS_DEFS } from "./practice-sync-status-defs";

describe("the practice sync status words", () => {
	it("name every value that the API lists", () => {
		expect(Object.keys(PRACTICE_SYNC_STATUS_DEFS).sort()).toStrictEqual(
			[...PracticeSyncStatusSchema.examples].sort(),
		);
	});
});
