import assert from "node:assert/strict";
import { describe, test } from "node:test";

import { builtImages } from "./built-images.ts";

const DIGEST = `sha256:${"a".repeat(64)}`;

void describe("the images that this run built", () => {
	void test("are none when the build handed over nothing", () => {
		assert.deepEqual([...builtImages(undefined)], []);
		assert.deepEqual([...builtImages("")], []);
		assert.deepEqual([...builtImages("{}")], []);
	});

	void test("keep the digest of each image", () => {
		assert.deepEqual([...builtImages(JSON.stringify({ server: DIGEST }))], [["server", DIGEST]]);
	});

	void test("refuse a value that is not a map of digests, so no job falls back to a tag", () => {
		for (const input of [
			"invalid",
			"null",
			"[]",
			JSON.stringify({ server: "" }),
			JSON.stringify({ server: "latest" }),
			JSON.stringify({ server: null }),
			JSON.stringify({ server: DIGEST.toUpperCase() }),
		]) {
			assert.throws(() => builtImages(input), input);
		}
	});
});
