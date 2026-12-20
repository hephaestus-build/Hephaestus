import assert from "node:assert/strict";
import { test } from "node:test";

import { panelSize, parseLink, parseUiMessage } from "./messages.ts";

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

await test("parseUiMessage: accepts exactly a reviewed report with the team and the item", () => {
	const reviewed = {
		type: "reviewed",
		node: "1:2",
		workspaceSlug: "demo",
		teamId: "t1",
		itemId: 7,
	};
	assert.deepStrictEqual(parseUiMessage(reviewed), reviewed);
	for (const bad of [
		{ ...reviewed, itemId: 0 },
		{ ...reviewed, itemId: 1.5 },
		{ ...reviewed, itemId: "7" },
		{ ...reviewed, teamId: "" },
		{ ...reviewed, workspaceSlug: "x".repeat(129) },
		{ ...reviewed, node: "" },
		{ ...reviewed, extra: true },
		{ type: "reviewed", node: "1:2", workspaceSlug: "demo", teamId: "t1" },
	]) {
		assert.equal(parseUiMessage(bad), undefined);
	}
});

await test("parseLink: reads back what the panel stored, and nothing else", () => {
	const link = { workspaceSlug: "demo", teamId: "t1", itemId: 7 };
	assert.deepStrictEqual(parseLink(link), link);
	assert.equal(parseLink({ ...link, itemId: -1 }), undefined);
	assert.equal(parseLink("demo"), undefined);
	assert.equal(parseLink(null), undefined);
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
		{ type: "preview", excluded: [], headers: [], teamId: "t1" },
	]) {
		assert.equal(parseUiMessage(value), undefined);
	}
});
