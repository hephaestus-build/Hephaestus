import { describe, expect, it } from "vitest";

import { OVERVIEW_ORDER, overviewRows, SHARES_A_ROW } from "./overview-order";

describe("overviewRows", () => {
	it("puts narrow blocks that follow each other in one row and every other block alone", () => {
		expect(overviewRows(["flows", "years", "reviewing", "newcomers", "trends"])).toStrictEqual([
			["flows"],
			["years"],
			["reviewing", "newcomers"],
			["trends"],
		]);
	});

	it("starts a new row when a wide block stands between two narrow ones", () => {
		expect(overviewRows(["reviewing", "flows", "newcomers"])).toStrictEqual([
			["reviewing"],
			["flows"],
			["newcomers"],
		]);
	});

	it("names each block once, and only blocks of the order share a row", () => {
		expect(new Set(OVERVIEW_ORDER).size).toBe(OVERVIEW_ORDER.length);
		expect([...SHARES_A_ROW].every((block) => OVERVIEW_ORDER.includes(block))).toBe(true);
	});
});
