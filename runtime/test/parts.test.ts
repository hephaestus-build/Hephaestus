import assert from "node:assert/strict";
import { test } from "node:test";
import { partsOf } from "#src/reviews/runs/parts.ts";

await test("a long text is sent whole and no part splits a character", () => {
	const text = `${"a".repeat(524_287)}\u{1F600}${"b".repeat(600_000)}`;
	const parts = partsOf(text);
	assert.equal(parts.length, 3);
	assert.equal(parts.join(""), text);
	assert.ok(parts.every((part) => part.isWellFormed()));
	// The largest JSON escape of a full part still fits into one callback.
	const [worst = ""] = partsOf("\u0001".repeat(600_000));
	assert.ok(JSON.stringify(worst).length < 4 * 1024 * 1024 - 4096);
});
