import { describe, expect, it } from "vitest";

import { exactCount, shownFigure, shownSum, sumText } from "./small-counts";

const sum = (...figures: (number | null)[]) => shownSum(figures.map(shownFigure));

describe("sumText", () => {
	it("is the number when nothing is withheld, zero included", () => {
		expect(sumText(sum(3, 4))).toBe("7");
		expect(sumText(sum(0, 0))).toBe("0");
		expect(exactCount(sum(3, 4))).toBe(7);
	});

	it("is a lower bound, and no number to compare, when a part is withheld", () => {
		expect(sumText(sum(6, null))).toBe("At least 6");
		expect(exactCount(sum(6, null))).toBeUndefined();
	});

	it("shows no count when all the figures are withheld", () => {
		expect(sumText(null)).toBe("Not shown");
		expect(sumText(sum(null, 0))).toBe("Not shown");
		expect(sumText(sum(null, null))).toBe("Not shown");
	});
});
