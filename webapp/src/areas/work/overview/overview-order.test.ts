import { describe, expect, it } from "vitest";

import { OVERVIEW_ORDER, overviewRows, SHARES_A_ROW } from "./overview-order";

describe("overviewRows", () => {
	it("puts narrow blocks that follow each other in one row and every other block alone", () => {
		expect(
			overviewRows(["openRequests", "reviewing", "newcomers", "measures", "places"]),
		).toStrictEqual([["openRequests"], ["reviewing", "newcomers", "measures"], ["places"]]);
	});

	it("starts a new row when a wide block stands between two narrow ones", () => {
		expect(overviewRows(["reviewing", "flows", "measures"])).toStrictEqual([
			["reviewing"],
			["flows"],
			["measures"],
		]);
	});

	it("names each block once in every view", () => {
		for (const order of Object.values(OVERVIEW_ORDER)) {
			expect(new Set(order).size).toBe(order.length);
		}
		expect([...SHARES_A_ROW].every((block) => OVERVIEW_ORDER.workspace.includes(block))).toBe(true);
	});
});
