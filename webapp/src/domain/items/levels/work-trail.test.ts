import type { HistoryState } from "@tanstack/react-router";
import { describe, expect, it } from "vitest";

import { itemLevel, listLevel, partLevel, personLevel, structureLevel } from "./level-kinds";
import { WORK_TRAIL_MAX, workLevelSteps } from "./work-trail";

/** The state of the history entry that a step leaves. */
const entry = (state: HistoryState = {}): HistoryState => state;

describe("workLevelSteps", () => {
	it("pushes a level that opens over the stack, and counts the pushes in a row", () => {
		const [step, ...rest] = workLevelSteps(["list:stage=review"], [itemLevel("412")]);
		expect(rest).toStrictEqual([]);
		expect(step?.detail).toStrictEqual(["list:stage=review", "item:412"]);
		expect(step?.state(entry({ detailPush: true, detailPushes: 1 }))).toStrictEqual({
			detailPush: true,
			detailPushes: 2,
		});
	});

	it("puts the item it replaced on the trail, and the trail of the entry it leaves before it", () => {
		const [step] = workLevelSteps(["list:stage=review", "item:412"], [itemLevel("498")]);
		expect(step?.detail).toStrictEqual(["list:stage=review", "item:498"]);
		expect(step?.state(entry({ detailPush: true, detailPushes: 2 }))).toStrictEqual({
			detailPush: false,
			detailPushes: undefined,
			workTrail: ["item:412"],
		});
		expect(step?.state(entry({ workTrail: ["item:231"] })).workTrail).toStrictEqual([
			"item:231",
			"item:412",
		]);
	});

	it.each([
		["an item over a part of another item", [itemLevel("498")], "item:412"],
		["a person pressed on a part", [personLevel("maya")], "item:412"],
		["the next part", [partLevel("file:a.ts:R:9")], "part:file:a.ts:R:4"],
		["the list under the item", [listLevel("stage=review")], "item:412"],
	])("names what Back returns to after %s", (_, levels, replaced) => {
		const [step] = workLevelSteps(["list:stage=review", "item:412", "part:file:a.ts:R:4"], levels);
		expect(step?.state(entry()).workTrail).toStrictEqual([replaced]);
	});

	it("names the person in front when a place replaces a person in a place", () => {
		const [step] = workLevelSteps(
			["github.team:atlas", "person:maya"],
			[structureLevel("github.team.atlas/api")],
		);
		expect(step?.detail).toStrictEqual(["github.team:atlas/api"]);
		expect(step?.state(entry()).workTrail).toStrictEqual(["person:maya"]);
	});

	it("keeps the last steps of a long way", () => {
		const long = Array.from({ length: WORK_TRAIL_MAX }, (_, index) => `item:${index}`);
		const [step] = workLevelSteps(["item:412"], [itemLevel("498")]);
		expect(step?.state(entry({ workTrail: long })).workTrail).toStrictEqual([
			...long.slice(1),
			"item:412",
		]);
	});

	it("opens an item and its part as two entries, and only the part when the item is open", () => {
		const both = [itemLevel("412"), partLevel("file:a.ts:R:4")];
		expect(workLevelSteps(["person:maya"], both).map(({ detail }) => detail)).toStrictEqual([
			["person:maya", "item:412"],
			["person:maya", "item:412", "part:file:a.ts:R:4"],
		]);
		expect(
			workLevelSteps(["person:maya", "item:412"], both).map(({ detail }) => detail),
		).toStrictEqual([["person:maya", "item:412", "part:file:a.ts:R:4"]]);
	});

	it.each([
		["the level in front", ["person:maya", "item:412"], itemLevel("412")],
		["a part with no item", ["person:maya"], partLevel("file:a.ts:R:4")],
		["a part with no item over a level of another kind", ["group:review"], partLevel("x")],
	])("adds no entry for %s", (_, current, level) => {
		expect(workLevelSteps(current, [level])).toStrictEqual([]);
	});

	it("replaces levels of a kind it does not place, as a step across", () => {
		const [step] = workLevelSteps(["group:review", "practice:tests"], [itemLevel("412")]);
		expect(step?.detail).toStrictEqual(["item:412"]);
		expect(step?.state(entry())).toMatchObject({
			detailPush: false,
			workTrail: ["practice:tests"],
		});
	});
});
