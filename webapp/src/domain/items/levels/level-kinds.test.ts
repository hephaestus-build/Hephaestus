import { describe, expect, it } from "vitest";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";

import { adapters } from "@/domain/integrations/registry";

import {
	itemLevel,
	itemOfLevel,
	levelContextAt,
	listLevel,
	parseWorkLevels,
	partLevel,
	personLevel,
	structureLevel,
	placeWorkLevel,
	WORK_LEVEL_KINDS,
	type WorkLevel,
} from "./level-kinds";

const result = { kind: "result", id: "9" } satisfies WorkLevel;

const refusesItemsWithoutANumber = (level: WorkLevel): boolean =>
	level.kind !== "item" || /^\d+$/u.test(level.id);

describe("itemLevel", () => {
	it("writes the type before the id, and reads both back", () => {
		const level = itemLevel("482", "github.pull_request");
		expect(level).toStrictEqual({ kind: "item", id: "github.pull_request:482" });
		expect(itemOfLevel(level.id)).toStrictEqual({ id: "482", type: "github.pull_request" });
	});

	it("reads an address from before the types as the id alone", () => {
		expect(itemLevel("482")).toStrictEqual({ kind: "item", id: "482" });
		expect(itemOfLevel("482")).toStrictEqual({ id: "482" });
	});

	it("keeps an id with a colon whole, with a type and without one", () => {
		expect(itemOfLevel("T01:C02:1700000000.000100")).toStrictEqual({
			id: "T01:C02:1700000000.000100",
		});
		expect(itemOfLevel(itemLevel("T01:C02", "slack.thread").id)).toStrictEqual({
			id: "T01:C02",
			type: "slack.thread",
		});
	});

	it("reads back every type that a tool names", () => {
		const types = adapters.flatMap(({ activityMeasures = [] }) =>
			activityMeasures.map(({ kind }) => kind),
		);
		expect(types.map((type) => itemOfLevel(itemLevel("482", type).id))).toStrictEqual(
			types.map((type) => ({ id: "482", type })),
		);
	});
});

describe("parseWorkLevels", () => {
	it("opens the deepest path: a person in a place, their item, and the exact part", () => {
		expect(
			parseWorkLevels(
				["github.team:atlas", "person:maya", "item:231", "part:file:src/SaveFlow.kt:R:44"],
				WORK_LEVEL_KINDS,
			),
		).toStrictEqual([
			{ kind: "structure", id: "github.team.atlas" },
			{ kind: "person", id: "maya" },
			{ kind: "item", id: "231" },
			{ kind: "part", id: "file:src/SaveFlow.kt:R:44" },
		]);
	});

	it("opens a list over a person, and no list over a place", () => {
		expect(
			parseWorkLevels(["person:maya", "list:status=open", "item:231"], WORK_LEVEL_KINDS),
		).toHaveLength(3);
		expect(
			parseWorkLevels(["github.team:atlas", "list:status=open"], WORK_LEVEL_KINDS),
		).toHaveLength(1);
		expect(parseWorkLevels(["list:status=open", "person:maya"], WORK_LEVEL_KINDS)).toHaveLength(1);
	});

	it.each([
		["a part with no item under it", ["person:maya", "part:message:1712.33"], 1],
		["a result with no item under it", ["github.team:atlas", "result:9"], 1],
		["a result over a part", ["item:231", "part:sticky:12", "result:9"], 2],
		["a second item", ["list:stage=review", "item:231", "item:412"], 2],
		["a team over a person", ["person:maya", "github.team:atlas"], 1],
		["a team over a team", ["github.team:atlas", "github.team:atlas/api"], 1],
		["a third context", ["github.team:atlas", "person:maya", "list:type=github.issue"], 2],
		["a context over an item", ["item:231", "person:maya"], 1],
	])("stops at %s", (_name, raw, kept) => {
		expect(parseWorkLevels(raw, WORK_LEVEL_KINDS)).toHaveLength(kept);
	});

	it("stops at the first level the page refuses and drops what follows", () => {
		const levels = parseWorkLevels(
			["github.team:atlas", "item:not-a-number", "part:sticky:12"],
			WORK_LEVEL_KINDS,
			refusesItemsWithoutANumber,
		);
		expect(levels).toStrictEqual([{ kind: "structure", id: "github.team.atlas" }]);
	});

	it("drops a kind the page does not render", () => {
		expect(parseWorkLevels(["person:maya", "item:231"], ["person"])).toStrictEqual([
			{ kind: "person", id: "maya" },
		]);
	});
});

describe("levelContextAt", () => {
	it("gives the nearest level of each kind behind a depth", () => {
		const stack = [structureLevel("github.team.atlas/api"), personLevel("maya"), itemLevel("231")];
		expect(levelContextAt(stack, 2)).toStrictEqual({
			structure: "github.team.atlas/api",
			person: "maya",
		});
		expect(levelContextAt([...stack, partLevel("file:a.ts:R:1")], 3)).toStrictEqual({
			structure: "github.team.atlas/api",
			person: "maya",
			item: "231",
		});
	});
});

describe("placeWorkLevel", () => {
	const list = listLevel("stage=review");
	const pullRequest = itemLevel("482");
	const issue = itemLevel("412");
	const line = partLevel("file:src/SaveFlow.kt:R:44");
	const team = structureLevel("github.team.atlas/platform");
	const maya = personLevel("maya");

	it.each([
		["an item over a list", [list], pullRequest, [list, pullRequest]],
		["a part over its item", [list, pullRequest], line, [list, pullRequest, line]],
		["a person over the place they work in", [team], maya, [team, maya]],
		["the first level over the page", [], pullRequest, [pullRequest]],
	])("opens %s and keeps what was open", (_name, stack, level, placed) => {
		expect(placeWorkLevel(stack, level)).toStrictEqual({ stack: placed, pushed: true });
	});

	it.each([
		["a linked issue in the place of the pull request", [list, pullRequest], issue, [list, issue]],
		[
			"a linked issue in its place, closing the part",
			[list, pullRequest, line],
			issue,
			[list, issue],
		],
		["a result in the place of the part", [pullRequest, line], result, [pullRequest, result]],
		[
			"an inner place in the place of the outer one",
			[team],
			structureLevel("github.team.atlas/api"),
			[structureLevel("github.team.atlas/api")],
		],
		[
			"the next person of the same place",
			[team, maya],
			personLevel("chen"),
			[team, personLevel("chen")],
		],
		[
			"a person from an item as that person alone",
			[team, maya, pullRequest],
			personLevel("chen"),
			[personLevel("chen")],
		],
		[
			"a place from a person as that place alone",
			[team, maya],
			structureLevel("github.team.atlas/api"),
			[structureLevel("github.team.atlas/api")],
		],
		["a list from a place as that list alone", [team], list, [list]],
	])("puts %s", (_name, stack, level, placed) => {
		expect(placeWorkLevel(stack, level)).toStrictEqual({ stack: placed, pushed: false });
	});

	it("closes down to a level that is already open", () => {
		expect(placeWorkLevel([list, pullRequest, line], pullRequest)).toStrictEqual({
			stack: [list, pullRequest],
			pushed: false,
		});
	});

	it("does not open a part that has no item to belong to", () => {
		expect(placeWorkLevel([team], line)).toStrictEqual({ stack: [team], pushed: false });
	});

	it("puts a review where the part was, and returns to the part the same way", () => {
		const review = { kind: "review", id: "41" } satisfies WorkLevel;
		expect(placeWorkLevel([list, pullRequest, line], review)).toStrictEqual({
			stack: [list, pullRequest, review],
			pushed: false,
		});
		expect(placeWorkLevel([list, pullRequest, review], line)).toStrictEqual({
			stack: [list, pullRequest, line],
			pushed: false,
		});
	});

	it("opens a review with no item behind it, and its evidence starts at the work", () => {
		const review = { kind: "review", id: "41" } satisfies WorkLevel;
		expect(placeWorkLevel([], review)).toStrictEqual({ stack: [review], pushed: true });
		expect(parseWorkLevels(["review:41"], WORK_LEVEL_KINDS)).toStrictEqual([review]);
		expect(placeWorkLevel([review], pullRequest)).toStrictEqual({
			stack: [pullRequest],
			pushed: false,
		});
	});

	it("never builds a stack that the address would not open again", () => {
		const links = [
			team,
			maya,
			list,
			pullRequest,
			issue,
			line,
			result,
			{ kind: "review", id: "41" } satisfies WorkLevel,
			personLevel("chen"),
		];
		let stack: WorkLevel[] = [];
		for (const level of [...links, ...[...links].reverse(), ...links]) {
			({ stack } = placeWorkLevel(stack, level));
			const address = stack.map(detailStackKey);
			expect(parseWorkLevels(address, WORK_LEVEL_KINDS)).toStrictEqual(stack);
			expect(stack.length).toBeLessThanOrEqual(4);
		}
	});
});
