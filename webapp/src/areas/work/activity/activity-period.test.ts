import { describe, expect, it } from "vitest";

import {
	periodFromSearch,
	periodQuery,
	periodSearch,
	previousPeriodLabel,
} from "./activity-period";

describe("periodFromSearch", () => {
	it("reads a custom period only when both days are valid and in order", () => {
		expect(periodFromSearch({ range: "1y", from: "2026-03-01", to: "2026-03-31" })).toStrictEqual({
			kind: "custom",
			from: new Date(2026, 2, 1),
			to: new Date(2026, 2, 31),
		});
		expect(periodFromSearch({ range: "1y", from: "2026-03-31", to: "2026-03-01" })).toStrictEqual({
			kind: "preset",
			preset: "1y",
		});
		expect(periodFromSearch({ range: "30d", from: "2026-03-01" })).toStrictEqual({
			kind: "preset",
			preset: "30d",
		});
	});
});

describe("periodSearch", () => {
	it("writes a custom period as its days and clears the preset, and the other way round", () => {
		const custom = {
			kind: "custom",
			from: new Date(2026, 2, 1),
			to: new Date(2026, 2, 31),
		} as const;
		expect(periodSearch(custom)).toStrictEqual({
			range: undefined,
			from: "2026-03-01",
			to: "2026-03-31",
		});
		expect(periodSearch({ kind: "preset", preset: "1y" })).toStrictEqual({
			range: "1y",
			from: undefined,
			to: undefined,
		});
	});
});

describe("periodQuery", () => {
	it("leaves a preset to the server and ends a custom period at the night after its last day", () => {
		expect(periodQuery({ kind: "preset", preset: "90d" })).toStrictEqual({ range: "90d" });
		expect(
			periodQuery({ kind: "custom", from: new Date(2026, 2, 1), to: new Date(2026, 2, 31) }),
		).toStrictEqual({ range: "custom", from: new Date(2026, 2, 1), to: new Date(2026, 3, 1) });
	});
});

describe("previousPeriodLabel", () => {
	it("names the period before as the label of a figure, without an article", () => {
		expect(previousPeriodLabel({ kind: "preset", preset: "90d" })).toBe("Previous 90 days");
		expect(
			previousPeriodLabel({
				kind: "custom",
				from: new Date(2026, 2, 1),
				to: new Date(2026, 2, 1),
			}),
		).toBe("Day before");
	});
});
