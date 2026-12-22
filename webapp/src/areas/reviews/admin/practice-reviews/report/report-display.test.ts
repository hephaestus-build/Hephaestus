import { describe, expect, it } from "vitest";

import { reviewReasonSentence } from "@/components/practice-vocabulary/review-status-defs";

import { knownReasonSentence, withheldSentence } from "./report-display";

describe("withheldSentence", () => {
	it("says a known reason in the words of the shared registry", () => {
		expect(withheldSentence("LEGACY_AMBIGUOUS_RESULTS")).toBe(
			reviewReasonSentence("LEGACY_AMBIGUOUS_RESULTS"),
		);
	});
	it("keeps the generic fallback for an unknown reason", () => {
		expect(knownReasonSentence("UNKNOWN_REASON")).toBeUndefined();
		expect(withheldSentence("UNKNOWN_REASON")).toBe(
			"Withheld for a recorded reason that this page cannot describe yet.",
		);
	});
});
