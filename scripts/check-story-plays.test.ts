import assert from "node:assert/strict";
import { test } from "node:test";

import {
	DEFAULT_SIZE,
	failures,
	type Result,
	shardOf,
	storyIds,
	viewportSize,
} from "./check-story-plays.ts";

const OPTIONS = {
	reflow: { name: "Reflow (320px)", styles: { width: "320px", height: "568px" } },
	broken: { name: "Broken", styles: { width: "50%", height: "568px" } },
};

const result = (id: string, outcome: Result["outcome"]): Result => ({
	id,
	size: DEFAULT_SIZE,
	outcome,
	detail: "",
});

await test("a story that names a viewport opens at that viewport's size", () => {
	assert.deepEqual(viewportSize({ key: "reflow", options: OPTIONS }), { width: 320, height: 568 });
});

await test("a story that names no viewport keeps the default size", () => {
	assert.equal(viewportSize({ key: undefined, options: OPTIONS }), undefined);
	assert.equal(viewportSize({ key: "", options: OPTIONS }), undefined);
});

await test("a viewport the preview does not define, or not in px, fails", () => {
	assert.throws(() => viewportSize({ key: "watch", options: OPTIONS }), /does not define/u);
	assert.throws(() => viewportSize({ key: "broken", options: OPTIONS }), /in px/u);
});

await test("a story that fails once fails the check, and the rerun only labels it", () => {
	const first = [result("a", "play-failed"), result("b", "timeout"), result("c", "passed")];
	const rerun = [result("a", "play-failed"), result("b", "passed")];
	assert.deepEqual(
		failures(first, rerun).map(({ id, repeat }) => [id, repeat]),
		[
			["a", "consistent"],
			["b", "intermittent"],
		],
	);
});

await test("the index lists stories, not docs", () => {
	const index = {
		v: 5,
		entries: {
			"button--default": { id: "button--default", type: "story" },
			"button--docs": { id: "button--docs", type: "docs" },
		},
	};
	assert.deepEqual(storyIds(index), ["button--default"]);
	assert.throws(() => storyIds({ entries: [] }), /JSON object/u);
});

await test("shards split the catalog between them, each story in one shard", () => {
	const ids = ["a", "b", "c", "d", "e"];
	const shards = ["1/2", "2/2"].map((shard) => shardOf(ids, shard));
	assert.deepEqual(shards, [
		["a", "c", "e"],
		["b", "d"],
	]);
	assert.deepEqual(shardOf(ids, "1/1"), ids);
	assert.throws(() => shardOf(ids, "3/2"), /--shard/u);
	assert.throws(() => shardOf(ids, "two"), /--shard/u);
});
