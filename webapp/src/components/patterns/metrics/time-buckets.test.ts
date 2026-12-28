import { describe, expect, it } from "vitest";

import { deltaPhrase, utcBucketLabel, utcStartLabel } from "./time-buckets";

const day = (month: number, date: number) => new Date(Date.UTC(2026, month - 1, date));

describe("utcBucketLabel", () => {
	const span = { from: day(6, 25), to: day(9, 24) };
	it("clips weeks to the actual days counted, excluding the upper bound", () => {
		expect(utcBucketLabel(day(6, 22), "WEEK", span)).toMatch(/^25\s*–\s*28 June 2026 \(UTC\)$/u);
		expect(utcBucketLabel(day(9, 21), "WEEK", span)).toMatch(
			/^21\s*–\s*23 September 2026 \(UTC\)$/u,
		);
		expect(utcBucketLabel(day(7, 6), "WEEK", span)).toMatch(/^6\s*–\s*12 July 2026 \(UTC\)$/u);
	});

	it("names a whole month by its name and a partial one by its days", () => {
		expect(utcBucketLabel(day(7, 1), "MONTH", span)).toBe("July 2026 (UTC)");
		expect(utcBucketLabel(day(6, 1), "MONTH", span)).toMatch(/^25\s*–\s*30 June 2026 \(UTC\)$/u);
		expect(utcBucketLabel(day(9, 1), "MONTH", span)).toMatch(
			/^1\s*–\s*23 September 2026 \(UTC\)$/u,
		);
	});

	it("names a day by its UTC weekday", () => {
		expect(utcBucketLabel(day(9, 22), "DAY", span)).toBe("Tuesday 22 September (UTC)");
	});
});

describe("deltaPhrase", () => {
	it("sets a count against the period before in words, without a verdict", () => {
		expect(deltaPhrase(7, 3, "the previous 30 days")).toBe("4 more than the previous 30 days");
		expect(deltaPhrase(1, 3, "the previous 7 days")).toBe("2 fewer than the previous 7 days");
		expect(deltaPhrase(5, 5, "the previous 12 months")).toBe("Same as the previous 12 months");
	});
});

describe("utcStartLabel", () => {
	it("includes the year only across a UTC year boundary", () => {
		const september = day(9, 27).getTime();
		expect(utcStartLabel(day(9, 21), "DAY", september)).toBe("21 Sept");
		expect(utcStartLabel(day(9, 21), "WEEK", september)).toBe("21 Sept");
		const nextYear = Date.UTC(2027, 0, 1);
		expect(utcStartLabel(day(9, 1), "MONTH", nextYear)).toBe("Sept 2026");
		expect(utcStartLabel(day(9, 21), "DAY", nextYear)).toBe("21 Sept 2026");
	});
});
