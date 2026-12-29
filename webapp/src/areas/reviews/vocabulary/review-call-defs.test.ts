import { describe, expect, it } from "vitest";

import { statusValues } from "@/components/patterns/status/status-def";

import { REVIEW_CALL_STATE_DEFS, reviewCallReason, WAITING_CALL } from "./review-call-defs";

describe("review call vocabulary", () => {
	it("gives every state its own icon", () => {
		const icons = [
			WAITING_CALL.icon,
			...statusValues(REVIEW_CALL_STATE_DEFS).map((state) => REVIEW_CALL_STATE_DEFS[state].icon),
		];
		expect(new Set(icons).size).toBe(icons.length);
	});

	it("distinguishes a provider interruption, a lost attempt and reaching the time limit", () => {
		expect(reviewCallReason("PROVIDER_AWAY")).toMatch(/provider was unavailable/u);
		expect(reviewCallReason("INTERRUPTED")).toMatch(/attempt ended/u);
		expect(reviewCallReason("TIME")).toMatch(/time limit/u);
		expect(reviewCallReason("UNRECOGNIZED")).toBe("Unknown reason.");
	});
});
