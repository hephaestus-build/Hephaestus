import { describe, expect, it } from "vitest";

import { count, list, text } from "./feedback-text";

describe("list", () => {
	it.each([
		["one item stands alone", ["A"], ["A"]],
		["two items are joined by and", ["A", "B"], ["A", " and ", "B"]],
		["three items take commas and a final and", ["A", "B", "C"], ["A", ", ", "B", " and ", "C"]],
	])("%s", (_name, items: string[], expected: string[]) => {
		expect(list(items.map((item) => [text(item)]))).toStrictEqual(
			expected.map((segment) => text(segment)),
		);
	});
});

describe("count", () => {
	it.each([
		[1, undefined, "one practice"],
		[9, undefined, "nine practices"],
		[10, undefined, "10 practices"],
		[3, true, "3 practices"],
	])("writes %i as the prose does", (n: number, digits: boolean | undefined, expected: string) => {
		expect(count(n, "practice", "practices", digits)).toBe(expected);
	});
});
