import assert from "node:assert/strict";
import { test } from "node:test";

import { panelSize, parseUiMessage } from "./messages.ts";

await test("show in file accepts only a bounded, nonempty list of node ids", () => {
	const request = { type: "show", id: 1, nodes: ["1:2", "1:3"] };
	assert.deepEqual(parseUiMessage(request), request);
	for (const nodes of [
		[],
		[""],
		[1],
		["x".repeat(129)],
		Array.from({ length: 5001 }, () => "1:2"),
	]) {
		assert.equal(parseUiMessage({ ...request, nodes }), undefined);
	}
	assert.equal(parseUiMessage({ ...request, id: "1" }), undefined);
	assert.equal(parseUiMessage({ ...request, extra: true }), undefined);
});

await test("panel size is bounded for both drag requests and stored sizes", () => {
	const size = { width: 420, height: 630 };
	assert.deepEqual(panelSize(size), size);
	assert.deepEqual(panelSize({ width: 20, height: 4000 }), { width: 300, height: 900 });
	const resize = { type: "resize", ...size, save: true };
	assert.deepEqual(parseUiMessage(resize), resize);
	for (const width of [null, "400", Number.NaN, Number.POSITIVE_INFINITY, 401.2]) {
		assert.equal(panelSize({ ...size, width }), undefined);
		assert.equal(parseUiMessage({ ...resize, width }), undefined);
	}
	assert.equal(parseUiMessage({ ...resize, save: 1 }), undefined);
	assert.equal(parseUiMessage({ ...resize, team: "extra" }), undefined);
});

await test("parseUiMessage: accepts exactly the node of a review, and exactly a board key", () => {
	const reviewed = { type: "reviewed", node: "1:2" };
	const board = { type: "board", key: "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88" };
	assert.deepStrictEqual(parseUiMessage(reviewed), reviewed);
	assert.deepStrictEqual(parseUiMessage(board), board);
	const start = { ...board, type: "start-board", seen: "Riverside Loop" };
	assert.deepStrictEqual(parseUiMessage(start), start);
	const keep = { type: "keep-board", seen: "Riverside Loop" };
	assert.deepStrictEqual(parseUiMessage(keep), keep);
	for (const bad of [
		{ ...reviewed, node: "" },
		{ ...reviewed, node: "x".repeat(129) },
		{ ...reviewed, node: 12 },
		{ ...reviewed, workspace: "demo" },
		{ type: "reviewed" },
		{ ...board, key: "not-a-key" },
		{ ...board, key: undefined },
		{ ...board, page: "0:1" },
		{ type: "board" },
		{ ...board, type: "start-board" },
		{ ...start, seen: 1 },
		{ ...start, key: "not-a-key" },
		{ ...start, type: "keep-board" },
		{ type: "keep-board" },
	]) {
		assert.equal(parseUiMessage(bad), undefined);
	}
});

await test("parseUiMessage: accepts exactly a preview request with the member's choices", () => {
	const request = {
		type: "preview",
		excluded: ["1:3", "1:2/1/1"],
		headers: [{ table: "1:2", row: true, column: false }],
	};
	assert.deepStrictEqual(parseUiMessage(request), request);
	assert.deepStrictEqual(parseUiMessage({ type: "preview", excluded: [], headers: [] }), {
		type: "preview",
		excluded: [],
		headers: [],
	});
});

await test("parseUiMessage: accepts exactly the request to remove the relaunch button", () => {
	assert.deepStrictEqual(parseUiMessage({ type: "remove-relaunch" }), { type: "remove-relaunch" });
	assert.equal(parseUiMessage({ type: "remove-relaunch", node: "1:2" }), undefined);
});

await test("parseUiMessage: ignores anything else, including an extra field", () => {
	for (const value of [
		undefined,
		null,
		"reviewed",
		{ type: "relaunch", enabled: true },
		{ type: "capture" },
		{ type: "preview" },
		{ type: "preview", excluded: ["1:1"] },
		{ type: "preview", excluded: [1], headers: [] },
		{ type: "preview", excluded: ["x".repeat(129)], headers: [] },
		{
			type: "preview",
			excluded: Array.from({ length: 5001 }, (_, index) => `1:${index}`),
			headers: [],
		},
		{ type: "preview", excluded: [], headers: [{ table: "1:2", row: true }] },
		{ type: "preview", excluded: [], headers: [{ table: "1:2", row: true, column: "no" }] },
		{
			type: "preview",
			excluded: [],
			headers: [{ table: "1:2", row: true, column: false, extra: 1 }],
		},
		{ type: "preview", excluded: [], headers: [], extra: 1 },
	]) {
		assert.equal(parseUiMessage(value), undefined);
	}
});
