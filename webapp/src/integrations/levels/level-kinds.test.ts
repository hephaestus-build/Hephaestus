import { describe, expect, it } from "vitest";

import {
	itemLevel,
	levelContextAt,
	parseWorkLevels,
	partLevel,
	personLevel,
	placeLevel,
	WORK_LEVEL_KINDS,
	type WorkLevel,
} from "./level-kinds";

const refusesItemsWithoutANumber = (level: WorkLevel): boolean =>
	level.kind !== "item" || /^\d+$/u.test(level.id);

describe("parseWorkLevels", () => {
	it("opens the whole path from a place down to a result", () => {
		expect(
			parseWorkLevels(
				["person:maya", "item:231", "part:file:src/SaveFlow.kt:R:44", "result:9"],
				WORK_LEVEL_KINDS,
			),
		).toStrictEqual([
			{ kind: "person", id: "maya" },
			{ kind: "item", id: "231" },
			{ kind: "part", id: "file:src/SaveFlow.kt:R:44" },
			{ kind: "result", id: "9" },
		]);
	});

	it.each([
		["a part", ["person:maya", "part:message:1712.33"]],
		["a result", ["place:atlas", "result:9"]],
	])("stops at %s with no item behind it", (_name, raw) => {
		expect(parseWorkLevels(raw, WORK_LEVEL_KINDS)).toHaveLength(1);
	});

	it("stops at the first level the page refuses and drops what follows", () => {
		const levels = parseWorkLevels(
			["place:atlas", "item:not-a-number", "part:sticky:12"],
			WORK_LEVEL_KINDS,
			refusesItemsWithoutANumber,
		);
		expect(levels).toStrictEqual([{ kind: "place", id: "atlas" }]);
	});

	it("drops a kind the page does not render", () => {
		expect(parseWorkLevels(["person:maya", "item:231"], ["person"])).toStrictEqual([
			{ kind: "person", id: "maya" },
		]);
	});
});

describe("levelContextAt", () => {
	it("gives the nearest level of each kind behind a depth", () => {
		const stack = [
			placeLevel("atlas"),
			placeLevel("atlas/api"),
			personLevel("maya"),
			itemLevel("231"),
		];
		expect(levelContextAt(stack, 3)).toStrictEqual({ place: "atlas/api", person: "maya" });
		expect(levelContextAt([...stack, partLevel("file:a.ts:R:1")], 4)).toStrictEqual({
			place: "atlas/api",
			person: "maya",
			item: "231",
		});
	});
});
