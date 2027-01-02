import { it, expect } from "vitest";
import { ReleaseCheckFailureSchema, ReleaseCheckStatusSchema } from "@/api/schemas.gen";
import {
	RELEASE_CHECK_FAILURE_LABELS,
	RELEASE_CHECK_STATUS_DEFS,
} from "@/modules/operations/releases/release-check-status-defs";

it("the release check failure words name every value that the API lists", () => {
	expect(Object.keys(RELEASE_CHECK_FAILURE_LABELS).sort()).toStrictEqual(
		[...ReleaseCheckFailureSchema.examples].sort(),
	);
});

it("the release check status words name every value that the API lists", () => {
	expect(Object.keys(RELEASE_CHECK_STATUS_DEFS).sort()).toStrictEqual(
		[...ReleaseCheckStatusSchema.examples].sort(),
	);
});
