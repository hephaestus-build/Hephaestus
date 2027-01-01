import assert from "node:assert/strict";
import { test } from "node:test";

import { due, nextMoment } from "#src/moments.ts";

await test("live delivery and replay choose the same steps over six weeks", () => {
	const week = 7 * 86_400_000;
	const start = Date.parse("2026-01-01T00:00:00Z");
	const moments = [6, 1, 3, 1].map((weeks, index) => ({
		workspace: "one",
		run: "run",
		cause: "root",
		step: String(index),
		until: start + weeks * week,
	}));
	const pending = new Set(moments);
	const order = [];
	while (pending.size > 0) {
		const at = nextMoment(pending, Infinity);
		const ready = due(pending, at);
		assert.ok(ready.length);
		for (const entry of ready) {
			pending.delete(entry);
			order.push(entry);
		}
	}
	assert.deepEqual(order, due(moments, start + 6 * week));
	assert.deepEqual(
		order.map((entry) => entry.step),
		["1", "3", "2", "0"],
	);
	assert.equal(nextMoment(moments, start), start);
	assert.deepEqual(due(moments, start), []);
});
