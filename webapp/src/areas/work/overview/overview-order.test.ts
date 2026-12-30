import { describe, expect, it } from "vitest";

import { ACTIVITY_ORDER, activityRows, OVERVIEW_ORDER, SHARES_A_ROW } from "./overview-order";

describe("activityRows", () => {
	it("puts narrow parts that follow each other in one row and every other part alone", () => {
		expect(activityRows(["measures", "reviewing", "newcomers", "flows", "years"])).toStrictEqual([
			["measures", "reviewing", "newcomers"],
			["flows"],
			["years"],
		]);
	});

	it("starts a new row when a wide part stands between two narrow ones", () => {
		expect(activityRows(["reviewing", "flows", "measures"])).toStrictEqual([
			["reviewing"],
			["flows"],
			["measures"],
		]);
	});

	it("names each section once in every view, and each part of Activity once", () => {
		for (const order of [...Object.values(OVERVIEW_ORDER), ACTIVITY_ORDER]) {
			expect(new Set(order).size).toBe(order.length);
		}
		expect([...SHARES_A_ROW].every((part) => ACTIVITY_ORDER.includes(part))).toBe(true);
	});
});
