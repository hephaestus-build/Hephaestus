import { describe, expect, it } from "vitest";

import { statusValues } from "@/components/patterns/status/status-def";

import { REVIEW_STEP_STATE_DEFS } from "./review-step-defs";

describe("review step vocabulary", () => {
	it("gives every state its own icon", () => {
		const icons = statusValues(REVIEW_STEP_STATE_DEFS).map(
			(state) => REVIEW_STEP_STATE_DEFS[state].icon,
		);
		expect(new Set(icons).size).toBe(icons.length);
	});
});
