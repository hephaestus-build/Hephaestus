import { describe, expect, it } from "vitest";

import { reviewOrdinalLabel } from "./review-groups";

describe("reviewOrdinalLabel", () => {
	it.each([
		[1, undefined],
		[2, "Review 2"],
		[3, "Review 3"],
		[4, "Review 4"],
		[11, "Review 11"],
		[12, "Review 12"],
		[112, "Review 112"],
	])("labels position %i as %s", (position, label) => {
		expect(reviewOrdinalLabel(position)).toBe(label);
	});

	it("counts the item's reviews when it knows them", () => {
		expect(reviewOrdinalLabel(2, 3)).toBe("Review 2 of 3");
		expect(reviewOrdinalLabel(4, 3)).toBe("Review 4");
	});

	it("names the first run too once the work has more than one", () => {
		expect(reviewOrdinalLabel(1, 2)).toBe("Review 1 of 2");
		expect(reviewOrdinalLabel(1, 1)).toBeUndefined();
		expect(reviewOrdinalLabel(1)).toBeUndefined();
	});
});
