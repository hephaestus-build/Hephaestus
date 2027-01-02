import { describe, expect, it } from "vitest";

import { groupByDay } from "./day-groups";

const NOW = new Date(2026, 8, 22, 21, 30);

const row = (id: string, at: Date) => ({ id, at });

describe("groupByDay", () => {
	it("keeps the order of the rows and never repeats a heading", () => {
		const days = groupByDay(
			[
				row("a", new Date(2026, 8, 22, 18, 0)),
				row("b", new Date(2026, 8, 22, 9, 0)),
				row("c", new Date(2026, 8, 21, 9, 0)),
				row("d", new Date(2025, 11, 31, 9, 0)),
			],
			(entry) => entry.at,
			NOW,
		);
		expect(days.map((day) => [day.label, day.rows.map((entry) => entry.id)])).toStrictEqual([
			["Tuesday, 22 September", ["a", "b"]],
			["Monday, 21 September", ["c"]],
			["Wednesday, 31 December 2025", ["d"]],
		]);
	});
});
