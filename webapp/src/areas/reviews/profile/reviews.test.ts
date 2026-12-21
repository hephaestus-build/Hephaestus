import { describe, expect, it } from "vitest";

import { resultSummary } from "./reviews";

describe("resultSummary", () => {
	it("names the practice when a met result has no summary", () => {
		expect(resultSummary({ practiceName: "Product language" })).toBe("Product language");
		expect(resultSummary({ summary: "  ", practiceName: "Product language" })).toBe(
			"Product language",
		);
	});

	it("keeps the summary when there is one", () => {
		expect(
			resultSummary({ summary: " Each commit carries one concern ", practiceName: "Commits" }),
		).toBe("Each commit carries one concern");
	});
});
