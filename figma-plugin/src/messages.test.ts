import assert from "node:assert/strict";
import { test } from "node:test";

import { parseUiMessage } from "./messages.ts";

await test("parseUiMessage: accepts exactly a relaunch request", () => {
	assert.deepStrictEqual(parseUiMessage({ type: "relaunch", enabled: true }), {
		type: "relaunch",
		enabled: true,
	});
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

await test("parseUiMessage: ignores anything else, including an extra field", () => {
	for (const value of [
		undefined,
		null,
		"relaunch",
		{ type: "relaunch" },
		{ type: "relaunch", enabled: "yes" },
		{ type: "relaunch", enabled: true, teamId: "t1" },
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

await test("parseUiMessage: pairing commands only accept their declared fields", () => {
	const pairingId = "12345678-1234-1234-1234-123456789abc";
	for (const request of [{ type: "pairing-load" }, { type: "pairing-open", pairingId }]) {
		assert.deepEqual(parseUiMessage(request), request);
	}
	for (const request of [
		{ type: "pairing-load", unexpected: true },
		{ type: "pairing-open", pairingId, origin: "https://example.test" },
		{ type: "pairing-open", pairingId: 123 },
		{ type: "pairing-open", pairingId: "x".repeat(129) },
	]) {
		assert.equal(parseUiMessage(request), undefined);
	}
});
