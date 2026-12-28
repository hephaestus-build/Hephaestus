import { afterEach, describe, expect, it, vi } from "vitest";

import type { LlmBudgetChoice } from "@/api/types.gen";

import { usageReport, withOwnProvider } from "./fixtures";

import {
	addMonths,
	averageSpend,
	budgetResetDayLabel,
	budgetUsedPercent,
	canStepForwardFrom,
	currentMonthUtc,
	formatDayLabel,
	formatMonthLabel,
	formatUsageDay,
	isCurrentMonthUtc,
	jobTypeLabel,
	projectBudget,
	purseCap,
	pursesOf,
	type UnchosenState,
	unchosenState,
} from "./usage-utils";

describe("jobTypeLabel", () => {
	it("names a job type that no current call writes by its stored value", () => {
		expect(jobTypeLabel("PRACTICE_REVIEW")).toBe("Reviews");
		expect(jobTypeLabel("PULL_REQUEST_REVIEW")).toBe("PULL_REQUEST_REVIEW");
	});
});

afterEach(() => {
	vi.useRealTimers();
});

function nowAt(iso: string) {
	vi.useFakeTimers();
	vi.setSystemTime(new Date(iso));
}

describe("which month is now", () => {
	it("answers both questions no for a month later than this one", () => {
		nowAt("2026-07-15T00:00:00.000Z");
		expect(isCurrentMonthUtc("2026-08")).toBe(false);
		expect(canStepForwardFrom("2026-08")).toBe(false);
	});

	it("is the current month only on the month itself", () => {
		nowAt("2026-07-15T00:00:00.000Z");
		expect(isCurrentMonthUtc("2026-07")).toBe(true);
		expect(isCurrentMonthUtc("2026-06")).toBe(false);
	});

	it("steps forward from any month before this one, across a year boundary", () => {
		nowAt("2026-01-01T00:00:00.000Z");
		expect(canStepForwardFrom("2025-12")).toBe(true);
		expect(canStepForwardFrom("2026-01")).toBe(false);
	});

	it("reads the month in UTC, not the viewer's timezone", () => {
		nowAt("2026-07-31T23:30:00.000Z");
		expect(currentMonthUtc()).toBe("2026-07");
		expect(isCurrentMonthUtc("2026-07")).toBe(true);
		expect(isCurrentMonthUtc("2026-08")).toBe(false);
	});
});

describe("addMonths", () => {
	it.each([
		["forward", "2026-07", 1, "2026-08"],
		["backward", "2026-07", -1, "2026-06"],
		["forward over a year end", "2026-12", 1, "2027-01"],
		["backward over a year start", "2026-01", -1, "2025-12"],
		["a whole year at a time", "2026-03", -12, "2025-03"],
	])("steps %s", (_name, month, delta, expected) => {
		expect(addMonths(month, delta)).toBe(expected);
	});

	it("lands on a month that has no 31st without rolling into the next one", () => {
		// Stepping a month with the day left in place puts January 31 into March.
		expect(addMonths("2026-01", 1)).toBe("2026-02");
	});
});

describe("month and day labels", () => {
	it("names a month by the month it is in UTC, whatever the viewer's offset", () => {
		expect(formatMonthLabel("2026-07")).toContain("2026");
		expect(formatMonthLabel("2026-07")).not.toContain("June");
		expect(formatMonthLabel("2026-01")).not.toContain("December");
	});

	it("labels a day by its UTC date, not the viewer's", () => {
		expect(formatUsageDay(new Date("2026-07-05T00:00:00.000Z"))).toBe("5 Jul");
		expect(formatDayLabel(new Date("2026-07-05T00:00:00.000Z"))).toBe("5 July");
		expect(formatUsageDay(new Date("2026-09-05T00:00:00.000Z"))).toBe("5 Sept");
	});

	it.each([
		["a day the server could not parse", "not a date"],
		["a missing day", undefined],
	])("shows a dash rather than 'Invalid Date' for %s", (_name, value) => {
		expect(formatUsageDay(value)).toBe("–");
	});
});

describe("budgetUsedPercent", () => {
	it("has no percentage to report without a cap", () => {
		expect(budgetUsedPercent(4.25, undefined)).toBeUndefined();
	});

	it("reads a $0 cap as fully used rather than dividing by zero", () => {
		expect(budgetUsedPercent(0, 0)).toBe(100);
	});

	it("reports the share of the cap consumed", () => {
		expect(budgetUsedPercent(8.4, 10)).toBeCloseTo(84);
	});
});

describe("budgetResetDayLabel", () => {
	it.each([
		["2026-07", "1 August"],
		["2026-12", "1 January"],
	])("names the first day after %s", (month, label) => {
		expect(budgetResetDayLabel(month)).toBe(label);
	});
});

describe("projectBudget", () => {
	const july = "2026-07";

	it("projects the day the cap is reached from the month's average pace", () => {
		const projection = projectBudget(8.4, 10, july, new Date("2026-07-10T12:00:00.000Z"));
		expect(projection?.projectedMonthEndUsd).toBeCloseTo(26.04);
		expect(projection?.reachedOn?.toISOString().slice(0, 10)).toBe("2026-07-12");
	});

	it("reports a month-end total instead when the pace never reaches the cap", () => {
		const projection = projectBudget(2, 10, july, new Date("2026-07-10T12:00:00.000Z"));
		expect(projection?.projectedMonthEndUsd).toBeCloseTo(6.2);
		expect(projection?.reachedOn).toBeNull();
	});

	it("never projects a day already past", () => {
		const projection = projectBudget(30, 10, july, new Date("2026-07-20T12:00:00.000Z"));
		expect(projection?.reachedOn?.toISOString().slice(0, 10)).toBe("2026-07-20");
	});

	it("projects spend without a limit and gives no exhaustion date", () => {
		expect(projectBudget(10, undefined, july, new Date("2026-07-10T12:00:00.000Z"))).toStrictEqual({
			projectedMonthEndUsd: 31,
			reachedOn: null,
		});
	});
	it("projects the last day when the pace only just reaches the cap", () => {
		// $1/day reaches a $31 cap exactly as the 31-day month ends.
		const projection = projectBudget(15, 31, july, new Date("2026-07-15T12:00:00.000Z"));
		expect(projection?.reachedOn?.toISOString().slice(0, 10)).toBe("2026-07-31");
	});

	it.each<[string, number, number | undefined, string, string]>([
		["the month is too young to extrapolate from", 8.4, 10, july, "2026-07-02T12:00:00.000Z"],
		["there is no spend to extrapolate from", 0, 10, july, "2026-07-10T12:00:00.000Z"],
		["the cap is $0, which pauses rather than projects", 8.4, 0, july, "2026-07-10T12:00:00.000Z"],
		["the month is not the one in progress", 8.4, 10, "2026-06", "2026-07-10T12:00:00.000Z"],
	])("says nothing when %s", (_name, spend, cap, month, now) => {
		expect(projectBudget(spend, cap, month, new Date(now))).toBeNull();
	});
});

describe("pursesOf", () => {
	it("shows only shared models while the server says the own provider is not in use", () => {
		expect(pursesOf({ ownProviderInUse: false })).toStrictEqual(["SHARED"]);
	});

	it("shows the own provider whenever the server says it is in use, spend or not", () => {
		expect(pursesOf({ ownProviderInUse: true })).toStrictEqual(["SHARED", "OWN_PROVIDER"]);
	});
});

describe("averageSpend", () => {
	it("averages a confirmed $0.00 to $0.00, and nothing over no runs or over unpriced ones", () => {
		expect(averageSpend(0, 4, 0)).toBe(0);
		expect(averageSpend(0, 0, 0)).toBeNull();
		expect(averageSpend(0, 4, 4)).toBeNull();
		expect(averageSpend(1, 4, 2)).toBe(0.25);
	});
});

describe("the cap a purse shows", () => {
	const zeroCap = {
		ownProviderMonthlyBudgetUsd: 0,
		ownProviderBudgetVerdict: "EXHAUSTED",
		ownProviderPaused: true,
	} as const;

	it("holds nothing back on an own provider that is not in use, even at $0", () => {
		expect(purseCap({ ...usageReport(), ...zeroCap }, "OWN_PROVIDER")).toStrictEqual({
			spendUsd: 0,
			capUsd: undefined,
			paused: false,
			verdict: "WITHIN",
			choice: undefined,
		});
	});

	it("pauses an own provider in use at its $0 cap", () => {
		expect(
			purseCap({ ...withOwnProvider(usageReport()), ...zeroCap }, "OWN_PROVIDER"),
		).toStrictEqual({
			spendUsd: 2.4,
			capUsd: 0,
			paused: true,
			verdict: "EXHAUSTED",
			choice: "LIMIT",
		});
	});

	it("reads the shared cap whether or not the own provider is in use", () => {
		expect(
			purseCap(
				{ ...usageReport(), instancePaused: true, instanceBudgetVerdict: "EXHAUSTED" },
				"SHARED",
			),
		).toStrictEqual({
			spendUsd: 13.48,
			capUsd: 25,
			paused: true,
			verdict: "EXHAUSTED",
			choice: "LIMIT",
		});
	});
});

describe("a budget that no person chose", () => {
	it.each<[LlmBudgetChoice | undefined, UnchosenState | null]>([
		["NOT_CHOSEN", "NOT_CHOSEN"],
		["NO_LIMIT_NOT_CHOSEN_BY_PERSON", "NO_LIMIT_NOT_CHOSEN_BY_PERSON"],
		["NO_LIMIT", null],
		["LIMIT", null],
		[undefined, null],
	])("reads %s as %s", (choice, state) => {
		expect(unchosenState(choice)).toBe(state);
	});
});
